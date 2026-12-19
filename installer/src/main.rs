#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod app;
mod ui;

use std::sync::Arc;

use eframe::egui;

fn load_icon() -> Arc<egui::IconData> {
    match ui::decode_png(include_bytes!("../assets/icon.png")) {
        Some((width, height, rgba)) => Arc::new(egui::IconData {
            rgba,
            width,
            height,
        }),
        None => Arc::new(egui::IconData::default()),
    }
}

impl eframe::App for app::InstallerApp {
    fn logic(&mut self, ctx: &egui::Context, _frame: &mut eframe::Frame) {
        self.logic(ctx);
    }

    fn ui(&mut self, ui: &mut egui::Ui, _frame: &mut eframe::Frame) {
        ui::draw(self, ui);
    }
}

fn main() -> eframe::Result {
    let options = eframe::NativeOptions {
        viewport: egui::ViewportBuilder::default()
            .with_title("Lunar Installer")
            .with_app_id("dev.lunar.installer")
            .with_inner_size([1080.0, 840.0])
            .with_min_inner_size([880.0, 720.0])
            .with_icon(load_icon()),
        centered: true,
        ..Default::default()
    };
    eframe::run_native(
        "Lunar Installer",
        options,
        Box::new(|cc| Ok(Box::new(app::InstallerApp::new(cc)))),
    )
}
