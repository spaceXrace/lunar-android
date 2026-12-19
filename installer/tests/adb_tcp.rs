use std::io::{Read, Write};
use std::net::{TcpListener, TcpStream};
use std::path::PathBuf;
use std::sync::atomic::AtomicBool;
use std::time::Duration;

use lunar_installer::adb::{AdbClient, AdbError, AdbTransport};
use lunar_installer::key::AdbKey;

const CNXN: u32 = u32::from_le_bytes(*b"CNXN");
const AUTH: u32 = u32::from_le_bytes(*b"AUTH");
const OPEN: u32 = u32::from_le_bytes(*b"OPEN");
const OKAY: u32 = u32::from_le_bytes(*b"OKAY");
const WRTE: u32 = u32::from_le_bytes(*b"WRTE");
const CLSE: u32 = u32::from_le_bytes(*b"CLSE");

struct Packet {
    cmd: u32,
    arg0: u32,
    arg1: u32,
    data: Vec<u8>,
}

fn read_packet(stream: &mut TcpStream) -> Packet {
    let mut header = [0u8; 24];
    stream.read_exact(&mut header).unwrap();
    let cmd = u32::from_le_bytes(header[0..4].try_into().unwrap());
    let arg0 = u32::from_le_bytes(header[4..8].try_into().unwrap());
    let arg1 = u32::from_le_bytes(header[8..12].try_into().unwrap());
    let length = u32::from_le_bytes(header[12..16].try_into().unwrap()) as usize;
    let magic = u32::from_le_bytes(header[20..24].try_into().unwrap());
    assert_eq!(magic, cmd ^ 0xffff_ffff);
    let mut data = vec![0u8; length];
    if length > 0 {
        stream.read_exact(&mut data).unwrap();
    }
    Packet {
        cmd,
        arg0,
        arg1,
        data,
    }
}

fn send_packet(stream: &mut TcpStream, cmd: u32, arg0: u32, arg1: u32, data: &[u8]) {
    let mut buffer = Vec::with_capacity(24 + data.len());
    buffer.extend_from_slice(&cmd.to_le_bytes());
    buffer.extend_from_slice(&arg0.to_le_bytes());
    buffer.extend_from_slice(&arg1.to_le_bytes());
    buffer.extend_from_slice(&(data.len() as u32).to_le_bytes());
    buffer.extend_from_slice(&0u32.to_le_bytes());
    buffer.extend_from_slice(&(cmd ^ 0xffff_ffff).to_le_bytes());
    buffer.extend_from_slice(data);
    stream.write_all(&buffer).unwrap();
}

fn temp_key() -> AdbKey {
    let path: PathBuf = std::env::temp_dir().join(format!(
        "lunar-adb-tcp-test-{}/adbkey.pk8",
        std::process::id()
    ));
    AdbKey::load_or_generate(&path, "lunar-installer@test").unwrap()
}

#[test]
fn authenticates_via_signature_then_pubkey_and_runs_shell() {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();

    let server = std::thread::spawn(move || {
        let (mut stream, _) = listener.accept().unwrap();
        stream
            .set_read_timeout(Some(Duration::from_secs(5)))
            .unwrap();

        let hello = read_packet(&mut stream);
        assert_eq!(hello.cmd, CNXN);
        // Pretend the key isn't known yet: ask for a signature.
        send_packet(&mut stream, AUTH, 1, 0, &[9u8; 20]);
        let signature = read_packet(&mut stream);
        assert_eq!(signature.cmd, AUTH);
        assert_eq!(signature.arg0, 2); // signature
        assert_eq!(signature.data.len(), 256);
        // Ask again so the client sends its public key.
        send_packet(&mut stream, AUTH, 1, 0, &[9u8; 20]);
        let public_key = read_packet(&mut stream);
        assert_eq!(public_key.cmd, AUTH);
        assert_eq!(public_key.arg0, 3); // RSAPUBLICKEY
        assert_eq!(*public_key.data.last().unwrap(), 0);
        let text = String::from_utf8_lossy(&public_key.data[..public_key.data.len() - 1]);
        let (b64, name) = text.split_once(' ').unwrap();
        assert_eq!(name, "lunar-installer@test");
        assert_eq!(b64.len(), 700);

        // Authorize.
        let banner = "device::ro.product.model=FakeTV;features=shell_v2,cmd;";
        send_packet(
            &mut stream,
            CNXN,
            0x0100_0000,
            1024 * 1024,
            banner.as_bytes(),
        );

        // Shell request.
        let open = read_packet(&mut stream);
        assert_eq!(open.cmd, OPEN);
        assert_eq!(
            String::from_utf8_lossy(&open.data),
            "shell:echo hello\0"
        );
        let local_id = open.arg0;
        let remote_id = 7u32;
        send_packet(&mut stream, OKAY, remote_id, local_id, &[]);
        send_packet(&mut stream, WRTE, remote_id, local_id, b"hello\n");
        let ack = read_packet(&mut stream);
        assert_eq!(ack.cmd, OKAY);
        assert_eq!(ack.arg0, local_id);
        assert_eq!(ack.arg1, remote_id);
        send_packet(&mut stream, CLSE, remote_id, local_id, &[]);
        let close = read_packet(&mut stream);
        assert_eq!(close.cmd, CLSE);
    });

    let key = temp_key();
    let cancel = AtomicBool::new(false);
    let mut client = AdbClient::connect(
        "127.0.0.1",
        port,
        &key,
        Duration::from_secs(5),
        Some(&cancel),
    )
    .expect("connect and authenticate");
    let output = client.shell("echo hello").expect("shell");
    assert_eq!(output.trim(), "hello");
    server.join().unwrap();
}

#[test]
fn connects_directly_when_tv_accepts_cnxn() {
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    let server = std::thread::spawn(move || {
        let (mut stream, _) = listener.accept().unwrap();
        let hello = read_packet(&mut stream);
        assert_eq!(hello.cmd, CNXN);
        send_packet(
            &mut stream,
            CNXN,
            0x0100_0000,
            1024 * 1024,
            b"device::ro.product.model=DirectTV;",
        );
        // Wait for close.
        let _ = stream.set_read_timeout(Some(Duration::from_millis(500)));
        let mut buf = [0u8; 64];
        let _ = stream.read(&mut buf);
    });
    let key = temp_key();
    let cancel = AtomicBool::new(false);
    let client = AdbClient::connect(
        "127.0.0.1",
        port,
        &key,
        Duration::from_secs(5),
        Some(&cancel),
    )
    .expect("connect");
    drop(client);
    server.join().unwrap();
}

#[test]
fn reports_refused_cancelled_and_auth_rejected() {
    // Refused
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    drop(listener);
    let key = temp_key();
    let cancel = AtomicBool::new(false);
    let error = AdbClient::connect(
        "127.0.0.1",
        port,
        &key,
        Duration::from_secs(1),
        Some(&cancel),
    )
    .err()
    .expect("should fail");
    assert!(matches!(error, AdbError::ConnectRefused(_)));

    // Rejected after signature + pubkey + third AUTH token.
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    let server = std::thread::spawn(move || {
        let (mut stream, _) = listener.accept().unwrap();
        let _ = read_packet(&mut stream);
        send_packet(&mut stream, AUTH, 1, 0, &[1u8; 20]);
        let _ = read_packet(&mut stream);
        send_packet(&mut stream, AUTH, 1, 0, &[1u8; 20]);
        let _ = read_packet(&mut stream);
        send_packet(&mut stream, AUTH, 1, 0, &[1u8; 20]);
        // Client should disconnect.
        let _ = read_packet(&mut stream);
    });
    let error = AdbClient::connect(
        "127.0.0.1",
        port,
        &key,
        Duration::from_secs(2),
        Some(&cancel),
    )
    .err()
    .expect("should reject");
    assert_eq!(error, AdbError::AuthRejected);
    let _ = server.join();

    // Cancelled while waiting for the Allow prompt.
    let listener = TcpListener::bind("127.0.0.1:0").unwrap();
    let port = listener.local_addr().unwrap().port();
    let server = std::thread::spawn(move || {
        let (mut stream, _) = listener.accept().unwrap();
        let _ = read_packet(&mut stream);
        send_packet(&mut stream, AUTH, 1, 0, &[1u8; 20]);
        let _ = read_packet(&mut stream);
        send_packet(&mut stream, AUTH, 1, 0, &[1u8; 20]);
        let _ = read_packet(&mut stream);
        // Then stay silent (prompt unanswered) until client destroys socket.
        std::thread::sleep(Duration::from_millis(200));
    });
    let cancel_flag = std::sync::Arc::new(AtomicBool::new(false));
    let cancel_clone = std::sync::Arc::clone(&cancel_flag);
    let thread = std::thread::spawn(move || {
        std::thread::sleep(Duration::from_millis(120));
        cancel_clone.store(true, std::sync::atomic::Ordering::Relaxed);
    });
    let error = AdbClient::connect(
        "127.0.0.1",
        port,
        &key,
        Duration::from_secs(10),
        Some(&cancel_flag),
    )
    .err()
    .expect("should cancel");
    assert_eq!(error, AdbError::Cancelled);
    let _ = thread.join();
    let _ = server.join();
}
