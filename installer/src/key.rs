use std::fs;
use std::path::Path;

use base64::Engine;
use rand::rngs::OsRng;
use rsa::pkcs1::DecodeRsaPrivateKey;
use rsa::pkcs8::{DecodePrivateKey, EncodePrivateKey};
use rsa::traits::{PrivateKeyParts, PublicKeyParts};
use rsa::{BigUint, RsaPrivateKey};

const MODULUS_BYTES: usize = 256;
const SHA1_DIGEST_INFO: [u8; 15] = [
    0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
];

pub fn default_key_name() -> String {
    let host = hostname::get()
        .ok()
        .and_then(|name| name.into_string().ok())
        .unwrap_or_else(|| "computer".to_string());
    format!("lunar-installer@{}", host)
}

/// Persistent ADB RSA key. Generates a 2048-bit PKCS#8 key on first run, or
/// reads an existing PKCS#8/PKCS#1 key (PEM or DER) if present.
pub struct AdbKey {
    private: RsaPrivateKey,
    name: String,
}

impl AdbKey {
    pub fn load_or_generate(path: &Path, name: &str) -> Result<Self, String> {
        if let Ok(data) = fs::read(path) {
            if !data.is_empty() {
                let private = parse_private_key(&data)?;
                return Ok(Self {
                    private,
                    name: name.to_string(),
                });
            }
        }

        let mut rng = OsRng;
        let private = RsaPrivateKey::new(&mut rng, 2048)
            .map_err(|e| format!("Couldn't generate an ADB key: {e}"))?;
        let der = private
            .to_pkcs8_der()
            .map_err(|e| format!("Couldn't encode the ADB key: {e}"))?
            .as_bytes()
            .to_vec();

        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent).map_err(|e| format!("Couldn't create the key folder: {e}"))?;
        }
        let temp = path.with_extension("tmp");
        fs::write(&temp, &der).map_err(|e| format!("Couldn't write the ADB key: {e}"))?;
        #[cfg(unix)]
        {
            use std::os::unix::fs::PermissionsExt;
            let _ = fs::set_permissions(&temp, fs::Permissions::from_mode(0o600));
        }
        let _ = fs::remove_file(path);
        fs::rename(&temp, path).map_err(|e| format!("Couldn't save the ADB key: {e}"))?;

        Ok(Self {
            private,
            name: name.to_string(),
        })
    }

    #[cfg(test)]
    pub fn from_private(private: RsaPrivateKey, name: &str) -> Self {
        Self {
            private,
            name: name.to_string(),
        }
    }

    /// Sign a 20-byte ADB auth token the way `adb` does: raw RSA private
    /// operation over PKCS#1 v1.5 padding of `DigestInfo(SHA-1) || token`.
    pub fn sign_token(&self, token: &[u8]) -> Result<Vec<u8>, String> {
        let ps_len = MODULUS_BYTES
            .checked_sub(SHA1_DIGEST_INFO.len() + token.len() + 3)
            .ok_or_else(|| "ADB auth token is too large".to_string())?;
        let mut padded = vec![0u8; MODULUS_BYTES];
        padded[0] = 0x00;
        padded[1] = 0x01;
        for byte in &mut padded[2..2 + ps_len] {
            *byte = 0xff;
        }
        padded[2 + ps_len] = 0x00;
        let digest_start = 3 + ps_len;
        padded[digest_start..digest_start + SHA1_DIGEST_INFO.len()]
            .copy_from_slice(&SHA1_DIGEST_INFO);
        let token_start = digest_start + SHA1_DIGEST_INFO.len();
        padded[token_start..token_start + token.len()].copy_from_slice(token);

        let message = BigUint::from_bytes_be(&padded);
        let signature = message.modpow(self.private.d(), self.private.n());
        let signature_bytes = signature.to_bytes_be();
        if signature_bytes.len() > MODULUS_BYTES {
            return Err("RSA signature is unexpectedly large".to_string());
        }
        let mut out = vec![0u8; MODULUS_BYTES];
        out[MODULUS_BYTES - signature_bytes.len()..].copy_from_slice(&signature_bytes);
        Ok(out)
    }

    /// The `base64(android_pubkey_blob) name` line Android expects for
    /// `AUTH(RSAPUBLICKEY)`. Callers append the terminating NUL.
    pub fn android_public_key_line(&self) -> Result<String, String> {
        let n = self.private.n();
        let n_be = pad_be(&n.to_bytes_be(), MODULUS_BYTES)?;
        let mut n_le = n_be.clone();
        n_le.reverse();

        let n_low = u32::from_le_bytes([n_le[0], n_le[1], n_le[2], n_le[3]]);
        // Newton iteration for n_low^-1 mod 2^32, then negate.
        let mut inverse: u32 = 1;
        for _ in 0..5 {
            inverse = inverse.wrapping_mul(2u32.wrapping_sub(n_low.wrapping_mul(inverse)));
        }
        let n0inv = inverse.wrapping_neg();

        let rr = (BigUint::from(1u8) << 4096usize) % n;
        let mut rr_le = pad_be(&rr.to_bytes_be(), MODULUS_BYTES)?;
        rr_le.reverse();

        let e_le = self.private.e().to_bytes_le();
        let mut e_bytes = [0u8; 4];
        for (i, b) in e_le.iter().take(4).enumerate() {
            e_bytes[i] = *b;
        }
        let e = u32::from_le_bytes(e_bytes);

        let mut blob = Vec::with_capacity(4 + 4 + MODULUS_BYTES + MODULUS_BYTES + 4);
        blob.extend_from_slice(&((MODULUS_BYTES as u32) / 4).to_le_bytes());
        blob.extend_from_slice(&n0inv.to_le_bytes());
        blob.extend_from_slice(&n_le);
        blob.extend_from_slice(&rr_le);
        blob.extend_from_slice(&e.to_le_bytes());

        let b64 = base64::engine::general_purpose::STANDARD.encode(&blob);
        Ok(format!("{} {}", b64, self.name))
    }
}

fn pad_be(bytes: &[u8], len: usize) -> Result<Vec<u8>, String> {
    if bytes.len() > len {
        return Err("RSA key is not 2048-bit".to_string());
    }
    let mut out = vec![0u8; len];
    out[len - bytes.len()..].copy_from_slice(bytes);
    Ok(out)
}

fn parse_private_key(data: &[u8]) -> Result<RsaPrivateKey, String> {
    if let Ok(text) = std::str::from_utf8(data) {
        if text.trim_start().starts_with("-----BEGIN") {
            if let Ok(key) = RsaPrivateKey::from_pkcs8_pem(text) {
                return Ok(key);
            }
            if let Ok(key) = RsaPrivateKey::from_pkcs1_pem(text) {
                return Ok(key);
            }
            return Err("The ADB key file is not a supported PEM private key.".to_string());
        }
    }
    RsaPrivateKey::from_pkcs8_der(data)
        .map_err(|e| format!("The ADB key file couldn't be parsed: {e}"))
}

#[cfg(test)]
mod tests {
    use super::*;
    use rsa::traits::PublicKeyParts;

    #[test]
    fn generates_persists_and_signs_valid_tokens() {
        let dir = std::env::temp_dir().join(format!("lunar-key-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("adbkey.pk8");

        let key = AdbKey::load_or_generate(&path, "lunar-installer@test").unwrap();
        let loaded = AdbKey::load_or_generate(&path, "lunar-installer@test").unwrap();
        let token = [7u8; 20];
        let sig = key.sign_token(&token).unwrap();
        assert_eq!(sig.len(), 256);
        assert_eq!(sig, loaded.sign_token(&token).unwrap());

        // Verify the raw RSA signature with the public key.
        let message = BigUint::from_bytes_be(&{
            let ps_len = 256 - SHA1_DIGEST_INFO.len() - token.len() - 3;
            let mut padded = vec![0u8; 256];
            padded[0] = 0;
            padded[1] = 1;
            for b in &mut padded[2..2 + ps_len] {
                *b = 0xff;
            }
            padded[2 + ps_len] = 0;
            padded[3 + ps_len..3 + ps_len + SHA1_DIGEST_INFO.len()]
                .copy_from_slice(&SHA1_DIGEST_INFO);
            padded[3 + ps_len + SHA1_DIGEST_INFO.len()..].copy_from_slice(&token);
            padded
        });
        let recovered = BigUint::from_bytes_be(&sig).modpow(key.private.e(), key.private.n());
        assert_eq!(recovered, message);

        let line = key.android_public_key_line().unwrap();
        let (b64, name) = line.split_once(' ').unwrap();
        assert_eq!(name, "lunar-installer@test");
        let blob = base64::engine::general_purpose::STANDARD.decode(b64).unwrap();
        assert_eq!(blob.len(), 4 + 4 + 256 + 256 + 4);
        assert_eq!(u32::from_le_bytes(blob[0..4].try_into().unwrap()), 64);
        assert_eq!(
            u32::from_le_bytes(blob[520..524].try_into().unwrap()),
            65537
        );

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn reads_pem_keys() {
        let dir = std::env::temp_dir().join(format!("lunar-key-pem-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let der_path = dir.join("adbkey.pk8");
        let key = AdbKey::load_or_generate(&der_path, "one").unwrap();
        let pem = key.private.to_pkcs8_pem(Default::default()).unwrap();
        let pem_path = dir.join("adbkey.pem");
        fs::write(&pem_path, pem.as_bytes()).unwrap();
        let loaded = AdbKey::load_or_generate(&pem_path, "two").unwrap();
        assert_eq!(
            loaded.sign_token(&[1u8; 20]).unwrap(),
            key.sign_token(&[1u8; 20]).unwrap()
        );
        assert_eq!(loaded.android_public_key_line().unwrap().split_once(' ').unwrap().1, "two");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn treats_empty_key_file_as_missing_and_errors_on_junk() {
        let dir = std::env::temp_dir().join(format!("lunar-key-bad-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("adbkey.pk8");
        fs::write(&path, b"").unwrap();
        let key = AdbKey::load_or_generate(&path, "test").unwrap();
        assert_eq!(key.sign_token(&[0u8; 20]).unwrap().len(), 256);

        let bad = dir.join("bad.pk8");
        fs::write(&bad, b"not a key").unwrap();
        assert!(AdbKey::load_or_generate(&bad, "test").is_err());
        let _ = fs::remove_dir_all(&dir);
    }
}
