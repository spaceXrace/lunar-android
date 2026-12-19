use std::fmt;
use std::io::{ErrorKind, Read, Write};
use std::net::{SocketAddr, TcpStream, ToSocketAddrs};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use crate::key::AdbKey;

const ADB_VERSION: u32 = 0x0100_0000;
const ADB_MAX_DATA: u32 = 1024 * 1024;
const ADB_AUTH_TOKEN: u32 = 1;
const ADB_AUTH_SIGNATURE: u32 = 2;
const ADB_AUTH_RSAPUBLICKEY: u32 = 3;
const HEADER_SIZE: usize = 24;
const IO_POLL_TIMEOUT: Duration = Duration::from_millis(150);
const PACKET_DEADLINE: Duration = Duration::from_secs(30);

const ADB_CNXN: u32 = u32::from_le_bytes(*b"CNXN");
const ADB_AUTH: u32 = u32::from_le_bytes(*b"AUTH");
const ADB_OPEN: u32 = u32::from_le_bytes(*b"OPEN");
const ADB_OKAY: u32 = u32::from_le_bytes(*b"OKAY");
const ADB_CLSE: u32 = u32::from_le_bytes(*b"CLSE");
const ADB_WRTE: u32 = u32::from_le_bytes(*b"WRTE");

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum AdbError {
    ConnectRefused(String),
    ConnectTimeout(String),
    Network(String),
    Timeout(String),
    AuthTimeout,
    AuthRejected,
    Cancelled,
    Protocol(String),
    Key(String),
}

impl fmt::Display for AdbError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            AdbError::ConnectRefused(e) => write!(f, "connection refused ({e})"),
            AdbError::ConnectTimeout(e) => write!(f, "connection timed out ({e})"),
            AdbError::Network(e) => write!(f, "{e}"),
            AdbError::Timeout(e) => write!(f, "{e}"),
            AdbError::AuthTimeout => write!(f, "ADB authentication timed out"),
            AdbError::AuthRejected => write!(f, "ADB authentication rejected"),
            AdbError::Cancelled => write!(f, "cancelled"),
            AdbError::Protocol(e) => write!(f, "{e}"),
            AdbError::Key(e) => write!(f, "{e}"),
        }
    }
}

impl std::error::Error for AdbError {}

pub trait AdbTransport {
    fn shell(&mut self, command: &str) -> Result<String, AdbError>;
    fn push(
        &mut self,
        data: &[u8],
        remote_path: &str,
        mode: u32,
        progress: &mut dyn FnMut(usize, usize),
    ) -> Result<(), AdbError>;
}

#[derive(Debug)]
struct Packet {
    cmd: u32,
    arg0: u32,
    arg1: u32,
    data: Vec<u8>,
}

enum StreamEvent {
    Okay,
    Write,
    Close,
}

/// A single raw-TCP ADB connection (port 5555 / "network debugging").
pub struct AdbClient {
    stream: TcpStream,
    max_data: u32,
    next_id: u32,
}

impl AdbClient {
    /// Connect and complete ADB's CNXN/AUTH handshake. If the TV has not seen
    /// this key before, it shows the Allow debugging prompt and this waits (up
    /// to `auth_timeout`) for acceptance.
    pub fn connect(
        host: &str,
        port: u16,
        key: &AdbKey,
        auth_timeout: Duration,
        cancel: Option<&AtomicBool>,
    ) -> Result<Self, AdbError> {
        let addrs: Vec<SocketAddr> = (host, port)
            .to_socket_addrs()
            .map_err(|e| AdbError::Network(format!("Couldn't resolve {host}: {e}")))?
            .collect();
        if addrs.is_empty() {
            return Err(AdbError::Network(format!("Couldn't resolve {host}")));
        }

        let mut stream = None;
        let mut last_error = None;
        for addr in addrs {
            if is_cancelled(cancel) {
                return Err(AdbError::Cancelled);
            }
            match TcpStream::connect_timeout(&addr, Duration::from_secs(5)) {
                Ok(socket) => {
                    stream = Some(socket);
                    break;
                }
                Err(error) => {
                    last_error = Some(match error.kind() {
                        ErrorKind::ConnectionRefused => {
                            AdbError::ConnectRefused(error.to_string())
                        }
                        ErrorKind::TimedOut => AdbError::ConnectTimeout(error.to_string()),
                        _ => AdbError::Network(error.to_string()),
                    });
                }
            }
        }
        let stream = stream.ok_or_else(|| {
            last_error.unwrap_or_else(|| AdbError::Network("connection failed".to_string()))
        })?;

        let _ = stream.set_nodelay(true);
        let _ = stream.set_read_timeout(Some(IO_POLL_TIMEOUT));
        let _ = stream.set_write_timeout(Some(Duration::from_secs(10)));

        let mut client = Self {
            stream,
            max_data: ADB_MAX_DATA,
            next_id: 0,
        };

        client.send_packet(
            ADB_CNXN,
            ADB_VERSION,
            ADB_MAX_DATA,
            b"host::lunar-installer\0",
        )?;

        let deadline = Instant::now() + auth_timeout;
        let mut tried_signature = false;
        let mut tried_public_key = false;

        loop {
            let packet = match client.recv_packet(deadline, cancel) {
                Ok(packet) => packet,
                Err(AdbError::Timeout(_)) if !is_cancelled(cancel) => return Err(AdbError::AuthTimeout),
                Err(error) => return Err(error),
            };
            match packet.cmd {
                ADB_CNXN => {
                    if packet.arg1 > 0 && packet.arg1 <= ADB_MAX_DATA {
                        client.max_data = packet.arg1;
                    }
                    return Ok(client);
                }
                ADB_AUTH => {
                    if packet.arg0 != ADB_AUTH_TOKEN {
                        return Err(AdbError::Protocol(format!(
                            "Unexpected AUTH type {}",
                            packet.arg0
                        )));
                    }
                    if !tried_signature {
                        let signature = key.sign_token(&packet.data).map_err(AdbError::Key)?;
                        client.send_packet(ADB_AUTH, ADB_AUTH_SIGNATURE, 0, &signature)?;
                        tried_signature = true;
                    } else if !tried_public_key {
                        let mut payload = key
                            .android_public_key_line()
                            .map_err(AdbError::Key)?
                            .into_bytes();
                        payload.push(0);
                        client.send_packet(ADB_AUTH, ADB_AUTH_RSAPUBLICKEY, 0, &payload)?;
                        tried_public_key = true;
                    } else {
                        return Err(AdbError::AuthRejected);
                    }
                }
                other => {
                    return Err(AdbError::Protocol(format!(
                        "Unexpected ADB packet {}",
                        command_name(other)
                    )));
                }
            }
        }
    }

    fn send_packet(&mut self, cmd: u32, arg0: u32, arg1: u32, data: &[u8]) -> Result<(), AdbError> {
        let checksum = data
            .iter()
            .fold(0u32, |acc, byte| acc.wrapping_add(*byte as u32));
        let mut header = [0u8; HEADER_SIZE];
        header[0..4].copy_from_slice(&cmd.to_le_bytes());
        header[4..8].copy_from_slice(&arg0.to_le_bytes());
        header[8..12].copy_from_slice(&arg1.to_le_bytes());
        header[12..16].copy_from_slice(&(data.len() as u32).to_le_bytes());
        header[16..20].copy_from_slice(&checksum.to_le_bytes());
        header[20..24].copy_from_slice(&(cmd ^ 0xffff_ffff).to_le_bytes());
        self.stream
            .write_all(&header)
            .and_then(|_| {
                if data.is_empty() {
                    Ok(())
                } else {
                    self.stream.write_all(data)
                }
            })
            .map_err(|e| AdbError::Network(format!("ADB send failed: {e}")))
    }

    fn read_exact_until(
        &mut self,
        length: usize,
        deadline: Instant,
        cancel: Option<&AtomicBool>,
    ) -> Result<Vec<u8>, AdbError> {
        if length == 0 {
            return Ok(Vec::new());
        }
        let mut output = vec![0u8; length];
        let mut got = 0usize;
        while got < length {
            if is_cancelled(cancel) {
                return Err(AdbError::Cancelled);
            }
            if Instant::now() >= deadline {
                return Err(AdbError::Timeout("ADB timeout".to_string()));
            }
            match self.stream.read(&mut output[got..]) {
                Ok(0) => {
                    return Err(AdbError::Protocol("ADB connection closed".to_string()));
                }
                Ok(read) => got += read,
                Err(error)
                    if matches!(
                        error.kind(),
                        ErrorKind::WouldBlock | ErrorKind::TimedOut | ErrorKind::Interrupted
                    ) =>
                {
                    continue;
                }
                Err(error) => {
                    return Err(AdbError::Network(format!("ADB read failed: {error}")));
                }
            }
        }
        Ok(output)
    }

    fn recv_packet(
        &mut self,
        deadline: Instant,
        cancel: Option<&AtomicBool>,
    ) -> Result<Packet, AdbError> {
        let header = self.read_exact_until(HEADER_SIZE, deadline, cancel)?;
        let cmd = u32::from_le_bytes(header[0..4].try_into().unwrap());
        let arg0 = u32::from_le_bytes(header[4..8].try_into().unwrap());
        let arg1 = u32::from_le_bytes(header[8..12].try_into().unwrap());
        let length = u32::from_le_bytes(header[12..16].try_into().unwrap()) as usize;
        let magic = u32::from_le_bytes(header[20..24].try_into().unwrap());
        if magic != (cmd ^ 0xffff_ffff) {
            return Err(AdbError::Protocol("ADB bad magic".to_string()));
        }
        if length > 16 * 1024 * 1024 {
            return Err(AdbError::Protocol(format!(
                "ADB packet too large: {length}"
            )));
        }
        let data = self.read_exact_until(length, deadline, cancel)?;
        Ok(Packet {
            cmd,
            arg0,
            arg1,
            data,
        })
    }

    fn open(&mut self, service: &str) -> Result<AdbStream<'_>, AdbError> {
        self.next_id = self.next_id.wrapping_add(1);
        if self.next_id == 0 {
            self.next_id = 1;
        }
        let local_id = self.next_id;
        let mut payload = service.as_bytes().to_vec();
        payload.push(0);
        self.send_packet(ADB_OPEN, local_id, 0, &payload)?;
        let deadline = Instant::now() + PACKET_DEADLINE;
        loop {
            let packet = self.recv_packet(deadline, None)?;
            if packet.arg1 != local_id {
                continue;
            }
            match packet.cmd {
                ADB_OKAY => {
                    return Ok(AdbStream {
                        client: self,
                        local_id,
                        remote_id: packet.arg0,
                        buf: Vec::new(),
                        closed: false,
                    });
                }
                ADB_CLSE => {
                    return Err(AdbError::Protocol("ADB open failed (CLSE)".to_string()));
                }
                _ => continue,
            }
        }
    }

    fn shell_impl(&mut self, command: &str) -> Result<String, AdbError> {
        let service = format!("shell:{command}");
        let mut stream = self.open(&service)?;
        let result = stream.read_all_until_close();
        stream.close();
        let bytes = result?;
        Ok(String::from_utf8_lossy(&bytes).into_owned())
    }

    fn push_impl(
        &mut self,
        data: &[u8],
        remote_path: &str,
        mode: u32,
        progress: &mut dyn FnMut(usize, usize),
    ) -> Result<(), AdbError> {
        let mut stream = self.open("sync:")?;
        let result = (|| -> Result<(), AdbError> {
            let info = format!("{remote_path},{mode}").into_bytes();
            let mut request = Vec::with_capacity(8 + info.len());
            request.extend_from_slice(b"SEND");
            request.extend_from_slice(&(info.len() as u32).to_le_bytes());
            request.extend_from_slice(&info);
            stream.write(&request)?;

            let chunk_size = 32_768usize;
            let mut pos = 0usize;
            while pos < data.len() {
                let end = (pos + chunk_size).min(data.len());
                let chunk = &data[pos..end];
                let mut packet = Vec::with_capacity(8 + chunk.len());
                packet.extend_from_slice(b"DATA");
                packet.extend_from_slice(&(chunk.len() as u32).to_le_bytes());
                packet.extend_from_slice(chunk);
                stream.write(&packet)?;
                pos = end;
                progress(pos, data.len());
            }

            let mtime = SystemTime::now()
                .duration_since(UNIX_EPOCH)
                .unwrap_or_default()
                .as_secs() as u32;
            let mut done = Vec::with_capacity(8);
            done.extend_from_slice(b"DONE");
            done.extend_from_slice(&mtime.to_le_bytes());
            stream.write(&done)?;

            let header = stream.read_exact(8)?;
            let sid = &header[0..4];
            let size = u32::from_le_bytes(header[4..8].try_into().unwrap()) as usize;
            if sid == b"FAIL" {
                let detail = if size > 0 {
                    stream.read_exact(size)?
                } else {
                    Vec::new()
                };
                return Err(AdbError::Protocol(format!(
                    "sync push failed: {}",
                    String::from_utf8_lossy(&detail)
                )));
            }
            if sid != b"OKAY" {
                return Err(AdbError::Protocol(format!(
                    "sync push unexpected reply {:?}",
                    String::from_utf8_lossy(sid)
                )));
            }
            Ok(())
        })();
        stream.close();
        result
    }
}

impl AdbTransport for AdbClient {
    fn shell(&mut self, command: &str) -> Result<String, AdbError> {
        self.shell_impl(command)
    }

    fn push(
        &mut self,
        data: &[u8],
        remote_path: &str,
        mode: u32,
        progress: &mut dyn FnMut(usize, usize),
    ) -> Result<(), AdbError> {
        self.push_impl(data, remote_path, mode, progress)
    }
}

struct AdbStream<'a> {
    client: &'a mut AdbClient,
    local_id: u32,
    remote_id: u32,
    buf: Vec<u8>,
    closed: bool,
}

impl AdbStream<'_> {
    fn pump(&mut self) -> Result<StreamEvent, AdbError> {
        let deadline = Instant::now() + PACKET_DEADLINE;
        loop {
            let packet = self.client.recv_packet(deadline, None)?;
            if packet.arg1 != self.local_id {
                continue;
            }
            match packet.cmd {
                ADB_OKAY => return Ok(StreamEvent::Okay),
                ADB_WRTE => {
                    self.client.send_packet(ADB_OKAY, self.local_id, packet.arg0, &[])?;
                    self.buf.extend_from_slice(&packet.data);
                    return Ok(StreamEvent::Write);
                }
                ADB_CLSE => {
                    let _ = self
                        .client
                        .send_packet(ADB_CLSE, self.local_id, self.remote_id, &[]);
                    self.closed = true;
                    return Ok(StreamEvent::Close);
                }
                _ => continue,
            }
        }
    }

    fn write(&mut self, data: &[u8]) -> Result<(), AdbError> {
        if self.closed {
            return Err(AdbError::Protocol("ADB stream closed".to_string()));
        }
        if data.is_empty() {
            return Ok(());
        }
        let chunk_size = self.client.max_data.clamp(1024, 65_536) as usize;
        for chunk in data.chunks(chunk_size) {
            self.client
                .send_packet(ADB_WRTE, self.local_id, self.remote_id, chunk)?;
            loop {
                match self.pump()? {
                    StreamEvent::Okay => break,
                    StreamEvent::Write => continue,
                    StreamEvent::Close => {
                        return Err(AdbError::Protocol(
                            "ADB stream closed during write".to_string(),
                        ));
                    }
                }
            }
        }
        Ok(())
    }

    fn read_exact(&mut self, length: usize) -> Result<Vec<u8>, AdbError> {
        while self.buf.len() < length {
            match self.pump()? {
                StreamEvent::Close => {
                    return Err(AdbError::Protocol(
                        "ADB stream closed before enough data".to_string(),
                    ));
                }
                _ => {}
            }
        }
        let out: Vec<u8> = self.buf.drain(..length).collect();
        Ok(out)
    }

    fn read_all_until_close(&mut self) -> Result<Vec<u8>, AdbError> {
        let mut out = std::mem::take(&mut self.buf);
        while !self.closed {
            self.pump()?;
            if !self.buf.is_empty() {
                out.append(&mut self.buf);
            }
        }
        Ok(out)
    }

    fn close(&mut self) {
        if self.closed {
            return;
        }
        let _ = self
            .client
            .send_packet(ADB_CLSE, self.local_id, self.remote_id, &[]);
        // Drain briefly until the device confirms close.
        let deadline = Instant::now() + Duration::from_millis(800);
        while !self.closed && Instant::now() < deadline {
            match self.pump() {
                Ok(StreamEvent::Close) | Err(_) => break,
                _ => {}
            }
        }
        self.closed = true;
    }
}

fn is_cancelled(cancel: Option<&AtomicBool>) -> bool {
    cancel
        .map(|flag| flag.load(Ordering::Relaxed))
        .unwrap_or(false)
}

fn command_name(cmd: u32) -> String {
    let bytes = cmd.to_le_bytes();
    if bytes.iter().all(|b| b.is_ascii_graphic()) {
        String::from_utf8_lossy(&bytes).into_owned()
    } else {
        format!("0x{cmd:08x}")
    }
}
