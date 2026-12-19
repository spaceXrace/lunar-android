fn main() {
    #[cfg(windows)]
    {
        let mut resource = winresource::WindowsResource::new();
        resource.set_icon("assets/icon.ico");
        resource.set("ProductName", "Lunar Installer");
        resource.set("FileDescription", "Lunar Launcher for Android — Desktop Installer");
        resource.set("CompanyName", "Lunar");
        resource.set("OriginalFilename", "lunar-installer.exe");
        resource.set("ProductVersion", env!("CARGO_PKG_VERSION"));
        resource.set("FileVersion", env!("CARGO_PKG_VERSION"));
        let _ = resource.compile();
    }
}
