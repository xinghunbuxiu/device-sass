use serde::Serialize;
use std::{
    collections::HashMap,
    env,
    io::Read,
    path::{Path, PathBuf},
    process::{Child, Command, Stdio},
    sync::Mutex,
    time::Duration,
};
use wait_timeout::ChildExt;

const COMMAND_TIMEOUT: Duration = Duration::from_secs(8);

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AdbDevice {
    pub serial: String,
    pub state: String,
    pub model: Option<String>,
    pub product: Option<String>,
    pub device: Option<String>,
    pub transport_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct AdbSnapshot {
    pub available: bool,
    pub adb_path: Option<String>,
    pub version: Option<String>,
    pub devices: Vec<AdbDevice>,
    pub error: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Eq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct ScrcpyStatus {
    pub available: bool,
    pub path: Option<String>,
    pub running_serials: Vec<String>,
}

pub struct AdbClient {
    executable: PathBuf,
}

impl AdbClient {
    pub fn discover() -> Result<Self, String> {
        find_adb().map(|executable| Self { executable })
            .ok_or_else(|| "ADB was not found. Install Android SDK Platform-Tools or add adb to PATH.".to_string())
    }

    pub fn from_path(path: impl Into<PathBuf>) -> Result<Self, String> {
        let executable = path.into();
        if !executable.is_file() {
            return Err("The configured ADB path is not a file.".to_string());
        }
        Ok(Self { executable })
    }

    pub fn executable(&self) -> &Path {
        &self.executable
    }

    pub fn version(&self) -> Result<String, String> {
        let output = run_process(&self.executable, &["version"], COMMAND_TIMEOUT)?;
        output.lines().next().map(str::to_string)
            .ok_or_else(|| "ADB returned an empty version response.".to_string())
    }

    pub fn devices(&self) -> Result<Vec<AdbDevice>, String> {
        let output = run_process(&self.executable, &["devices", "-l"], COMMAND_TIMEOUT)?;
        Ok(parse_devices(&output))
    }

    pub fn snapshot(&self) -> AdbSnapshot {
        let version = match self.version() {
            Ok(value) => value,
            Err(error) => return AdbSnapshot {
                available: false,
                adb_path: Some(self.executable.display().to_string()),
                version: None,
                devices: Vec::new(),
                error: Some(error),
            },
        };
        match self.devices() {
            Ok(devices) => AdbSnapshot {
                available: true,
                adb_path: Some(self.executable.display().to_string()),
                version: Some(version),
                devices,
                error: None,
            },
            Err(error) => AdbSnapshot {
                available: false,
                adb_path: Some(self.executable.display().to_string()),
                version: Some(version),
                devices: Vec::new(),
                error: Some(error),
            },
        }
    }

    pub fn pair(&self, endpoint: &str, pairing_code: &str) -> Result<String, String> {
        validate_endpoint(endpoint)?;
        if !(4..=12).contains(&pairing_code.len()) || !pairing_code.bytes().all(|b| b.is_ascii_digit()) {
            return Err("Pairing code must contain 4 to 12 digits.".to_string());
        }
        run_process(&self.executable, &["pair", endpoint, pairing_code], COMMAND_TIMEOUT)
            .map_err(|error| error.replace(pairing_code, "[REDACTED]"))
    }

    pub fn connect(&self, endpoint: &str) -> Result<String, String> {
        validate_endpoint(endpoint)?;
        run_process(&self.executable, &["connect", endpoint], COMMAND_TIMEOUT)
    }

    pub fn disconnect(&self, endpoint: &str) -> Result<String, String> {
        validate_endpoint(endpoint)?;
        run_process(&self.executable, &["disconnect", endpoint], COMMAND_TIMEOUT)
    }
}

#[derive(Default)]
pub struct ScrcpyProcessManager {
    children: Mutex<HashMap<String, Child>>,
}

impl ScrcpyProcessManager {
    pub fn status(&self) -> ScrcpyStatus {
        let running_serials = self.children.lock().map(|mut children| {
            children.retain(|_, child| child.try_wait().ok().flatten().is_none());
            children.keys().cloned().collect()
        }).unwrap_or_default();
        let path = find_scrcpy();
        ScrcpyStatus {
            available: path.is_some(),
            path: path.map(|value| value.display().to_string()),
            running_serials,
        }
    }

    pub fn start(&self, serial: &str, adb: &AdbClient) -> Result<(), String> {
        validate_serial(serial)?;
        let authorized = adb.devices()?.iter().any(|device| device.serial == serial && device.state == "device");
        if !authorized {
            return Err("The selected device is not in the authorized ADB state.".to_string());
        }
        let scrcpy = find_scrcpy().ok_or_else(|| "scrcpy was not found. Install the official binary or add it to PATH.".to_string())?;
        let mut children = self.children.lock().map_err(|_| "scrcpy process manager is unavailable.".to_string())?;
        if let Some(child) = children.get_mut(serial) {
            if child.try_wait().map_err(|error| format!("Unable to inspect scrcpy process: {error}"))?.is_none() {
                return Ok(());
            }
        }
        children.remove(serial);
        let title = format!("Lixh Device - {serial}");
        let mut child = Command::new(scrcpy)
            .args(["--serial", serial, "--window-title", &title])
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .map_err(|error| format!("Unable to start scrcpy: {error}"))?;
        std::thread::sleep(Duration::from_millis(700));
        if let Some(status) = child.try_wait().map_err(|error| format!("Unable to inspect scrcpy startup: {error}"))? {
            return Err(format!("scrcpy exited immediately ({status}). Check the desktop graphics environment and ADB connection."));
        }
        children.insert(serial.to_string(), child);
        Ok(())
    }

    pub fn stop(&self, serial: &str) -> Result<bool, String> {
        validate_serial(serial)?;
        let mut children = self.children.lock().map_err(|_| "scrcpy process manager is unavailable.".to_string())?;
        if let Some(mut child) = children.remove(serial) {
            let _ = child.kill();
            let _ = child.wait();
            Ok(true)
        } else {
            Ok(false)
        }
    }
}

impl Drop for ScrcpyProcessManager {
    fn drop(&mut self) {
        if let Ok(children) = self.children.get_mut() {
            for child in children.values_mut() {
                let _ = child.kill();
                let _ = child.wait();
            }
        }
    }
}

pub fn validate_endpoint(value: &str) -> Result<(), String> {
    if value.is_empty() || value.len() > 255 || value.chars().any(char::is_whitespace) || value.contains("://") {
        return Err("Endpoint must be a host and port, without whitespace or URL scheme.".to_string());
    }
    let (host, port, ipv6) = if let Some(rest) = value.strip_prefix('[') {
        let (address, suffix) = rest.split_once(']').ok_or("IPv6 endpoint is missing a closing bracket.")?;
        let port = suffix.strip_prefix(':').ok_or("Endpoint must include a port.")?;
        if address.parse::<std::net::Ipv6Addr>().is_err() {
            return Err("Invalid IPv6 address.".to_string());
        }
        (address, port, true)
    } else {
        let (host, port) = value.split_once(':').ok_or("Endpoint must use host:port format.")?;
        (host, port, false)
    };
    if host.is_empty() || host.len() > 200 || (!ipv6 && !host.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'-')) {
        return Err("Invalid endpoint host.".to_string());
    }
    let port = port.parse::<u16>().map_err(|_| "Port must be between 1 and 65535.")?;
    if port == 0 {
        return Err("Port must be between 1 and 65535.".to_string());
    }
    Ok(())
}

pub fn validate_serial(serial: &str) -> Result<(), String> {
    if serial.is_empty() || serial.len() > 255 || serial.starts_with('-')
        || !serial.bytes().all(|b| b.is_ascii_alphanumeric() || b". _:-[]".contains(&b) && b != b' ') {
        return Err("Invalid ADB device serial.".to_string());
    }
    Ok(())
}

pub fn parse_devices(output: &str) -> Vec<AdbDevice> {
    output.lines()
        .skip_while(|line| !line.starts_with("List of devices"))
        .skip(1)
        .filter_map(|line| {
            let mut fields = line.split_whitespace();
            let serial = fields.next()?.to_string();
            let state = fields.next()?.to_string();
            if serial.is_empty() { return None; }
            let mut model = None;
            let mut product = None;
            let mut device = None;
            let mut transport_id = None;
            for field in fields {
                if let Some((key, value)) = field.split_once(':') {
                    match key {
                        "model" => model = Some(value.replace('_', " ")),
                        "product" => product = Some(value.to_string()),
                        "device" => device = Some(value.to_string()),
                        "transport_id" => transport_id = Some(value.to_string()),
                        _ => {}
                    }
                }
            }
            Some(AdbDevice { serial, state, model, product, device, transport_id })
        })
        .collect()
}

fn find_adb() -> Option<PathBuf> {
    let name = if cfg!(target_os = "windows") { "adb.exe" } else { "adb" };
    for key in ["ANDROID_SDK_ROOT", "ANDROID_HOME"] {
        if let Some(root) = env::var_os(key) {
            let candidate = PathBuf::from(root).join("platform-tools").join(name);
            if candidate.is_file() { return Some(candidate); }
        }
    }
    env::var_os("PATH").and_then(|path| env::split_paths(&path)
        .map(|directory| directory.join(name)).find(|candidate| candidate.is_file()))
}

fn find_scrcpy() -> Option<PathBuf> {
    let name = if cfg!(target_os = "windows") { "scrcpy.exe" } else { "scrcpy" };
    if let Some(configured) = env::var_os("SCRCPY_PATH") {
        let candidate = PathBuf::from(configured);
        if candidate.is_file() { return Some(candidate); }
    }
    if let Some(path) = env::var_os("PATH") {
        if let Some(candidate) = env::split_paths(&path).map(|directory| directory.join(name)).find(|candidate| candidate.is_file()) {
            return Some(candidate);
        }
    }
    #[cfg(target_os = "macos")]
    for path in ["/opt/homebrew/bin/scrcpy", "/usr/local/bin/scrcpy"] {
        let candidate = PathBuf::from(path);
        if candidate.is_file() { return Some(candidate); }
    }
    #[cfg(target_os = "linux")]
    for path in ["/usr/bin/scrcpy", "/usr/local/bin/scrcpy"] {
        let candidate = PathBuf::from(path);
        if candidate.is_file() { return Some(candidate); }
    }
    None
}

fn run_process(executable: &Path, args: &[&str], timeout: Duration) -> Result<String, String> {
    let mut child = Command::new(executable)
        .args(args)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::piped())
        .spawn()
        .map_err(|error| format!("Unable to start process: {error}"))?;
    let stdout = child.stdout.take().map(|mut pipe| std::thread::spawn(move || {
        let mut value = String::new();
        let _ = pipe.read_to_string(&mut value);
        value
    }));
    let stderr = child.stderr.take().map(|mut pipe| std::thread::spawn(move || {
        let mut value = String::new();
        let _ = pipe.read_to_string(&mut value);
        value
    }));
    match child.wait_timeout(timeout).map_err(|error| format!("Unable to wait for process: {error}"))? {
        Some(status) => {
            let stdout = stdout.and_then(|handle| handle.join().ok()).unwrap_or_default();
            let stderr = stderr.and_then(|handle| handle.join().ok()).unwrap_or_default();
            if status.success() { Ok(stdout) }
            else if stderr.trim().is_empty() { Err(format!("Process exited with status {status}.")) }
            else { Err(stderr.trim().to_string()) }
        }
        None => {
            let _ = child.kill();
            let _ = child.wait();
            if let Some(handle) = stdout { let _ = handle.join(); }
            if let Some(handle) = stderr { let _ = handle.join(); }
            Err(format!("Process timed out after {} seconds.", timeout.as_secs()))
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{parse_devices, validate_endpoint, validate_serial};

    #[test]
    fn parses_online_offline_and_unauthorized_states() {
        let devices = parse_devices("List of devices attached\nR58 device product:foo model:Pixel_8 device:husky transport_id:1\n192.168.1.2:5555 offline\nABC unauthorized\n");
        assert_eq!(devices.len(), 3);
        assert_eq!(devices[0].state, "device");
        assert_eq!(devices[0].model.as_deref(), Some("Pixel 8"));
        assert_eq!(devices[1].state, "offline");
        assert_eq!(devices[2].state, "unauthorized");
    }

    #[test]
    fn validates_ipv4_hostname_and_ipv6_endpoints() {
        assert!(validate_endpoint("192.168.1.20:37123").is_ok());
        assert!(validate_endpoint("android-device.local:5555").is_ok());
        assert!(validate_endpoint("[2001:db8::1]:5555").is_ok());
    }

    #[test]
    fn rejects_invalid_endpoint_values() {
        for value in ["", "host", "host:0", "host:abc", "host name:5555", "tcp://host:5555", "host:5555;id"] {
            assert!(validate_endpoint(value).is_err(), "accepted {value}");
        }
        assert!(validate_endpoint("2001:db8::1:5555").is_err());
    }

    #[test]
    fn validates_serials_without_shell_metacharacters() {
        assert!(validate_serial("R58M123ABC").is_ok());
        assert!(validate_serial("192.168.1.20:5555").is_ok());
        assert!(validate_serial("device;id").is_err());
        assert!(validate_serial("-s").is_err());
        assert!(validate_serial("device name").is_err());
    }
}
