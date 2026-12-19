use std::sync::Arc;
use std::time::Instant;

use eframe::egui::{
    self, Align, Align2, Color32, CornerRadius, FontData, FontDefinitions, FontFamily, FontId,
    Layout, Margin, Pos2, Rect, RichText, Sense, Stroke, StrokeKind, TextStyle, Ui, Vec2,
};

use crate::app::{
    InstallerApp, MaintenanceAction, MaintenanceOutcome, Phase, ReleaseStatus, StageUi,
    StageUiStatus, WizardStep,
};
use lunar_installer::constants::{
    KEYBOARD_RELEASES_URL, KEYBOARD_REPO_URL, LAUNCHER_RELEASES_URL, LAUNCHER_REPO_URL,
};
use lunar_installer::install::{can_install_on, device_label, launcher_display_name};
use lunar_installer::util::{format_bytes, format_percent, open_url, platform_label};

// ------------------------------------------------------------------- palette

// Lunar Dark palette tokens (app/src/main/java/dev/lunar/home/ui/theme/LunarTheme.kt)
const SURFACE_DEEP: Color32 = Color32::from_rgb(10, 15, 30);
const TEXT: Color32 = Color32::from_rgb(238, 238, 238);
const BLUE: Color32 = Color32::from_rgb(143, 184, 255);
const CYAN: Color32 = Color32::from_rgb(64, 196, 255);
const GREEN: Color32 = Color32::from_rgb(142, 240, 189);
const AMBER: Color32 = Color32::from_rgb(255, 213, 138);
const RED: Color32 = Color32::from_rgb(255, 159, 166);
const DARK_INK: Color32 = Color32::from_rgb(9, 13, 22);

const CONTENT_WIDTH: f32 = 920.0;
const SIDE_MARGIN: f32 = 28.0;
const TOP_MARGIN: f32 = 26.0;

fn c(r: u8, g: u8, b: u8, a: u8) -> Color32 {
    Color32::from_rgba_unmultiplied(r, g, b, a)
}

fn muted() -> Color32 {
    c(184, 192, 204, 210)
}

fn faint() -> Color32 {
    c(184, 192, 204, 130)
}

fn family(name: &str) -> FontFamily {
    FontFamily::Name(Arc::from(name))
}

fn font_regular(size: f32) -> FontId {
    FontId::new(size, FontFamily::Proportional)
}

fn font_medium(size: f32) -> FontId {
    FontId::new(size, family("medium"))
}

fn font_semi(size: f32) -> FontId {
    FontId::new(size, family("semibold"))
}

fn mix(a: Color32, b: Color32, t: f32) -> Color32 {
    let t = t.clamp(0.0, 1.0);
    let f = |x: u8, y: u8| (x as f32 + (y as f32 - x as f32) * t).round() as u8;
    Color32::from_rgba_unmultiplied(f(a.r(), b.r()), f(a.g(), b.g()), f(a.b(), b.b()), f(a.a(), b.a()))
}

// -------------------------------------------------------------------- config

pub fn configure(ctx: &egui::Context) {
    let mut fonts = FontDefinitions::default();
    for (key, bytes) in [
        ("geist_regular", include_bytes!("../assets/geist_regular.ttf").as_slice()),
        ("geist_medium", include_bytes!("../assets/geist_medium.ttf").as_slice()),
        ("geist_semibold", include_bytes!("../assets/geist_semibold.ttf").as_slice()),
        ("hack_mono", include_bytes!("../assets/hack_mono.ttf").as_slice()),
    ] {
        fonts
            .font_data
            .insert(key.to_string(), Arc::new(FontData::from_static(bytes)));
    }
    // default_fonts is disabled to keep the binary small, so every family is
    // populated explicitly with embedded Geist / Hack subsets.
    fonts.families.insert(
        FontFamily::Proportional,
        vec!["geist_regular".to_string()],
    );
    fonts.families.insert(
        FontFamily::Monospace,
        vec!["hack_mono".to_string()],
    );
    for (name, key) in [
        ("medium", "geist_medium"),
        ("semibold", "geist_semibold"),
    ] {
        fonts.families.insert(
            family(name),
            vec![key.to_string(), "geist_regular".to_string()],
        );
    }
    ctx.set_fonts(fonts);
    ctx.set_theme(egui::ThemePreference::Dark);

    let mut visuals = egui::Visuals::dark();
    visuals.dark_mode = true;
    visuals.panel_fill = Color32::TRANSPARENT;
    visuals.window_fill = Color32::TRANSPARENT;
    visuals.override_text_color = Some(TEXT);
    visuals.hyperlink_color = CYAN;
    visuals.selection.bg_fill = c(64, 196, 255, 80);
    visuals.selection.stroke = Stroke::new(1.0, Color32::WHITE);
    visuals.extreme_bg_color = c(10, 15, 30, 190);
    visuals.faint_bg_color = c(255, 255, 255, 14);
    visuals.widgets.noninteractive.bg_fill = Color32::TRANSPARENT;
    visuals.widgets.noninteractive.bg_stroke = Stroke::new(1.0, c(255, 255, 255, 28));
    visuals.widgets.inactive.bg_fill = c(255, 255, 255, 22);
    visuals.widgets.inactive.weak_bg_fill = c(255, 255, 255, 20);
    visuals.widgets.inactive.bg_stroke = Stroke::new(1.0, c(255, 255, 255, 36));
    visuals.widgets.inactive.fg_stroke = Stroke::new(1.0, muted());
    visuals.widgets.hovered.weak_bg_fill = c(255, 255, 255, 34);
    visuals.widgets.hovered.bg_fill = c(255, 255, 255, 34);
    visuals.widgets.hovered.bg_stroke = Stroke::new(1.0, c(255, 255, 255, 62));
    visuals.widgets.hovered.fg_stroke = Stroke::new(1.0, TEXT);
    visuals.widgets.active.weak_bg_fill = c(255, 255, 255, 46);
    visuals.widgets.active.fg_stroke = Stroke::new(1.0, TEXT);
    ctx.set_visuals_of(egui::Theme::Dark, visuals);

    ctx.all_styles_mut(|style| {
        style.spacing.item_spacing = egui::vec2(8.0, 8.0);
        style.spacing.button_padding = egui::vec2(14.0, 8.0);
        style.spacing.interact_size = egui::vec2(36.0, 30.0);
        style.spacing.scroll.bar_width = 6.0;
        style.spacing.scroll.floating = true;
        style.text_styles.insert(
            TextStyle::Body,
            font_regular(14.0),
        );
        style.text_styles.insert(
            TextStyle::Button,
            font_semi(13.5),
        );
        style.text_styles.insert(
            TextStyle::Small,
            font_regular(12.0),
        );
        style.text_styles.insert(
            TextStyle::Heading,
            font_semi(20.0),
        );
        style.text_styles.insert(
            TextStyle::Monospace,
            FontId::new(11.5, FontFamily::Monospace),
        );
    });
}

pub fn decode_png(bytes: &[u8]) -> Option<(u32, u32, Vec<u8>)> {
    let mut decoder = png::Decoder::new(std::io::Cursor::new(bytes));
    decoder.set_transformations(png::Transformations::EXPAND | png::Transformations::STRIP_16);
    let mut reader = decoder.read_info().ok()?;
    let mut buffer = vec![0; reader.output_buffer_size()?];
    let info = reader.next_frame(&mut buffer).ok()?;
    let data = &buffer[..info.buffer_size()];
    let rgba = match info.color_type {
        png::ColorType::Rgba => data.to_vec(),
        png::ColorType::Rgb => {
            let mut out = Vec::with_capacity(data.len() / 3 * 4);
            for pixel in data.chunks_exact(3) {
                out.extend_from_slice(pixel);
                out.push(255);
            }
            out
        }
        png::ColorType::GrayscaleAlpha => {
            let mut out = Vec::with_capacity(data.len() * 2);
            for pixel in data.chunks_exact(2) {
                out.extend_from_slice(&[pixel[0], pixel[0], pixel[0], pixel[1]]);
            }
            out
        }
        png::ColorType::Grayscale => {
            let mut out = Vec::with_capacity(data.len() * 4);
            for &value in data {
                out.extend_from_slice(&[value, value, value, 255]);
            }
            out
        }
        png::ColorType::Indexed => return None,
    };
    Some((info.width, info.height, rgba))
}

pub fn load_texture(ctx: &egui::Context, name: &str, bytes: &[u8]) -> Option<egui::TextureHandle> {
    let (width, height, rgba) = decode_png(bytes)?;
    let color = egui::ColorImage::from_rgba_unmultiplied([width as usize, height as usize], &rgba);
    Some(ctx.load_texture(name, color, egui::TextureOptions::LINEAR))
}

/// Small smooth Lunar Dark gradient texture generated at runtime, so the app
/// ships no JPEG decoder or background image.
pub fn make_background_texture(ctx: &egui::Context) -> egui::TextureHandle {
    const WIDTH: usize = 320;
    const HEIGHT: usize = 180;
    let glows: [([f32; 3], f32, f32, f32, f32, f32); 3] = [
        ([30.0, 170.0, 190.0], 0.34, 0.55, 1.0, 0.70, 0.50),
        ([170.0, 80.0, 230.0], 0.38, 0.85, 0.30, 0.55, 0.60),
        ([70.0, 120.0, 255.0], 0.45, 0.18, 0.18, 0.60, 0.55),
    ];
    let mut pixels = Vec::with_capacity(WIDTH * HEIGHT);
    for y in 0..HEIGHT {
        let v = (y as f32 + 0.5) / HEIGHT as f32;
        for x in 0..WIDTH {
            let u = (x as f32 + 0.5) / WIDTH as f32;
            let mut rgb = [10.0_f32, 15.0, 30.0];
            for (glow, strength, cx, cy, rx, ry) in glows {
                let dx = (u - cx) / rx;
                let dy = (v - cy) / ry;
                let reach = (dx * dx + dy * dy).sqrt();
                let alpha = strength * (1.0 - reach / 0.7).clamp(0.0, 1.0);
                for channel in 0..3 {
                    rgb[channel] += (glow[channel] - rgb[channel]) * alpha;
                }
            }
            let vignette =
                1.0 - 0.18 * (((u - 0.5).powi(2) + (v - 0.5).powi(2)) * 2.2).clamp(0.0, 1.0);
            pixels.push(Color32::from_rgb(
                (rgb[0] * vignette).round().clamp(0.0, 255.0) as u8,
                (rgb[1] * vignette).round().clamp(0.0, 255.0) as u8,
                (rgb[2] * vignette).round().clamp(0.0, 255.0) as u8,
            ));
        }
    }
    let image = egui::ColorImage::new([WIDTH, HEIGHT], pixels);
    ctx.load_texture("lunar-dark", image, egui::TextureOptions::LINEAR)
}

// --------------------------------------------------------------- primitives

#[derive(Clone, Copy)]
enum BtnKind {
    Primary,
    Secondary,
    Ghost,
}

fn button_sized(
    ui: &mut Ui,
    text: &str,
    kind: BtnKind,
    enabled: bool,
    width: Option<f32>,
    height: Option<f32>,
) -> bool {
    let base_fg = match kind {
        BtnKind::Primary => DARK_INK,
        BtnKind::Secondary => TEXT,
        BtnKind::Ghost => muted(),
    };
    let fg = if enabled {
        base_fg
    } else {
        base_fg.gamma_multiply(0.45)
    };
    let font = font_semi(13.5);
    let galley = ui
        .painter()
        .layout_no_wrap(text.to_string(), font.clone(), fg);
    let text_size = galley.size();
    let desired = Vec2::new(
        width.unwrap_or((text_size.x + 28.0).max(46.0)),
        height.unwrap_or((text_size.y + 16.0).max(32.0)),
    );
    let sense = if enabled {
        Sense::click()
    } else {
        Sense::hover()
    };
    let (rect, response) = ui.allocate_exact_size(desired, sense);
    let hovered = enabled && response.hovered();
    let pressed = enabled && response.is_pointer_button_down_on();
    if hovered {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }
    let (fill, stroke) = if !enabled {
        let (fill, stroke) = match kind {
            BtnKind::Primary => (c(243, 247, 255, 255), Stroke::new(1.0, c(255, 255, 255, 190))),
            BtnKind::Secondary => (c(255, 255, 255, 20), Stroke::new(1.0, c(255, 255, 255, 40))),
            BtnKind::Ghost => (Color32::TRANSPARENT, Stroke::new(1.0, c(255, 255, 255, 32))),
        };
        (
            fill.gamma_multiply(0.38),
            Stroke::new(stroke.width, stroke.color.gamma_multiply(0.4)),
        )
    } else {
        match kind {
            BtnKind::Primary => (
                if hovered { Color32::WHITE } else { c(243, 247, 255, 255) },
                Stroke::new(1.0, c(255, 255, 255, 200)),
            ),
            BtnKind::Secondary => (
                if hovered { c(255, 255, 255, 40) } else { c(255, 255, 255, 20) },
                Stroke::new(
                    1.0,
                    if hovered { c(255, 255, 255, 70) } else { c(255, 255, 255, 42) },
                ),
            ),
            BtnKind::Ghost => (
                if hovered { c(255, 255, 255, 26) } else { Color32::TRANSPARENT },
                Stroke::new(
                    1.0,
                    if hovered { c(255, 255, 255, 62) } else { c(255, 255, 255, 32) },
                ),
            ),
        }
    };
    let fill = if pressed { fill.gamma_multiply(0.9) } else { fill };
    let radius = if height.unwrap_or(32.0) >= 42.0 { 14 } else { 11 };
    let painter = ui.painter();
    if fill != Color32::TRANSPARENT {
        painter.rect_filled(rect, CornerRadius::same(radius), fill);
    }
    if stroke.width > 0.0 && stroke.color.a() > 0 {
        painter.rect_stroke(rect, CornerRadius::same(radius), stroke, StrokeKind::Inside);
    }
    painter.text(
        rect.center(),
        Align2::CENTER_CENTER,
        text,
        font,
        fg,
    );
    response.clicked()
}

fn ghost_small(ui: &mut Ui, text: &str, enabled: bool) -> bool {
    button_sized(ui, text, BtnKind::Ghost, enabled, None, Some(30.0))
}

fn secondary_small(ui: &mut Ui, text: &str, enabled: bool) -> bool {
    button_sized(ui, text, BtnKind::Secondary, enabled, None, Some(30.0))
}

fn chip_button(ui: &mut Ui, text: &str, selected: bool, enabled: bool) -> bool {
    let fg = if selected {
        DARK_INK
    } else if enabled {
        c(240, 246, 255, 225)
    } else {
        faint()
    };
    let font = font_semi(12.5);
    let galley = ui
        .painter()
        .layout_no_wrap(text.to_string(), font.clone(), fg);
    let size = galley.size();
    let desired = Vec2::new(size.x + 36.0, size.y + 16.0);
    let (rect, response) = ui.allocate_exact_size(
        desired,
        if enabled { Sense::click() } else { Sense::hover() },
    );
    let hovered = enabled && response.hovered();
    if hovered {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }
    let painter = ui.painter();
    let (fill, stroke) = if selected {
        (
            c(243, 247, 255, 255),
            Stroke::new(1.0, c(255, 255, 255, 200)),
        )
    } else if hovered {
        (
            c(255, 255, 255, 32),
            Stroke::new(1.0, c(255, 255, 255, 64)),
        )
    } else {
        (
            c(255, 255, 255, 16),
            Stroke::new(1.0, c(255, 255, 255, 36)),
        )
    };
    painter.rect_filled(rect, CornerRadius::same(16), fill);
    painter.rect_stroke(rect, CornerRadius::same(16), stroke, StrokeKind::Inside);
    painter.circle_filled(
        Pos2::new(rect.left() + 14.0, rect.center().y),
        3.0,
        if selected { c(15, 159, 99, 255) } else { GREEN },
    );
    painter.text(
        Pos2::new(rect.left() + 24.0, rect.center().y),
        Align2::LEFT_CENTER,
        text,
        font,
        fg,
    );
    response.clicked()
}

fn glass_frame() -> egui::Frame {
    egui::Frame::new()
        .fill(c(17, 24, 39, 212))
        .stroke(Stroke::new(1.0, c(96, 188, 255, 48)))
        .corner_radius(24)
        .inner_margin(Margin::symmetric(22, 20))
        .shadow(egui::epaint::Shadow {
            offset: [0, 14],
            blur: 32,
            spread: 0,
            color: Color32::from_black_alpha(120),
        })
}

fn inset_frame() -> egui::Frame {
    egui::Frame::new()
        .fill(c(24, 32, 51, 172))
        .stroke(Stroke::new(1.0, c(255, 255, 255, 26)))
        .corner_radius(16)
        .inner_margin(Margin::symmetric(14, 12))
}

fn notice_frame(kind: NoticeKind) -> egui::Frame {
    let (r, g, b) = match kind {
        NoticeKind::Ok => (142u8, 240u8, 189u8),
        NoticeKind::Warn => (255u8, 208u8, 140u8),
        NoticeKind::Error => (255u8, 122u8, 132u8),
    };
    egui::Frame::new()
        .fill(c(r, g, b, 22))
        .stroke(Stroke::new(1.0, c(r, g, b, 68)))
        .corner_radius(12)
        .inner_margin(Margin::symmetric(12, 10))
}

#[derive(Clone, Copy)]
enum NoticeKind {
    Ok,
    Warn,
    Error,
}

fn notice_text_color(kind: NoticeKind) -> Color32 {
    match kind {
        NoticeKind::Ok => c(190, 248, 214, 245),
        NoticeKind::Warn => c(255, 226, 185, 240),
        NoticeKind::Error => c(255, 200, 204, 240),
    }
}

fn badge(ui: &mut Ui, text: &str, color: Color32) {
    egui::Frame::new()
        .fill(Color32::from_rgba_unmultiplied(color.r(), color.g(), color.b(), 28))
        .stroke(Stroke::new(
            1.0,
            Color32::from_rgba_unmultiplied(color.r(), color.g(), color.b(), 80),
        ))
        .corner_radius(14)
        .inner_margin(Margin::symmetric(7, 3))
        .show(ui, |ui| {
            ui.label(
                RichText::new(text)
                    .size(10.0)
                    .family(family("semibold"))
                    .color(color),
            );
        });
}

fn draw_spinner(painter: &egui::Painter, center: Pos2, radius: f32, time: f64, color: Color32) {
    let start = (time * 4.2) as f32;
    let mut points = Vec::with_capacity(18);
    for index in 0..=16 {
        let angle = start + (index as f32 / 16.0) * std::f32::consts::PI * 1.35;
        points.push(Pos2::new(
            center.x + angle.cos() * radius,
            center.y + angle.sin() * radius,
        ));
    }
    painter.add(egui::Shape::line(points, Stroke::new(2.0, color)));
}

fn draw_check(painter: &egui::Painter, center: Pos2, size: f32, color: Color32) {
    let stroke = Stroke::new(1.8, color);
    let left = Pos2::new(center.x - size * 0.42, center.y + size * 0.02);
    let mid = Pos2::new(center.x - size * 0.1, center.y + size * 0.32);
    let right = Pos2::new(center.x + size * 0.46, center.y - size * 0.32);
    painter.line_segment([left, mid], stroke);
    painter.line_segment([mid, right], stroke);
}

fn draw_tv(painter: &egui::Painter, rect: Rect, color: Color32) {
    let stroke = Stroke::new(1.6, color);
    let screen = Rect::from_min_max(
        Pos2::new(rect.left() + 2.0, rect.top() + 3.0),
        Pos2::new(rect.right() - 2.0, rect.bottom() - 6.0),
    );
    painter.rect_stroke(screen, CornerRadius::same(4), stroke, StrokeKind::Inside);
    let center_x = rect.center().x;
    painter.line_segment(
        [
            Pos2::new(center_x - 5.0, rect.bottom() - 2.0),
            Pos2::new(center_x + 5.0, rect.bottom() - 2.0),
        ],
        stroke,
    );
    painter.line_segment(
        [
            Pos2::new(center_x, screen.bottom()),
            Pos2::new(center_x, rect.bottom() - 2.0),
        ],
        stroke,
    );
}

fn draw_home_icon(painter: &egui::Painter, center: Pos2, color: Color32) {
    let stroke = Stroke::new(1.8, color);
    let radius = 8.5;
    let points = vec![
        Pos2::new(center.x - radius, center.y + radius),
        Pos2::new(center.x - radius, center.y + 0.5),
        Pos2::new(center.x, center.y - radius),
        Pos2::new(center.x + radius, center.y + 0.5),
        Pos2::new(center.x + radius, center.y + radius),
        Pos2::new(center.x + 3.4, center.y + radius),
        Pos2::new(center.x + 3.4, center.y + 2.4),
        Pos2::new(center.x - 3.4, center.y + 2.4),
        Pos2::new(center.x - 3.4, center.y + radius),
        Pos2::new(center.x - radius, center.y + radius),
    ];
    painter.add(egui::Shape::line(points, stroke));
}

fn draw_box_icon(painter: &egui::Painter, center: Pos2, color: Color32) {
    let stroke = Stroke::new(1.8, color);
    let body = Rect::from_center_size(center, Vec2::new(21.0, 14.0));
    painter.rect_stroke(body, CornerRadius::same(4), stroke, StrokeKind::Inside);
    painter.circle_filled(
        Pos2::new(body.right() - 4.5, body.center().y),
        1.4,
        color,
    );
}

fn draw_apk_icon(painter: &egui::Painter, rect: Rect, color: Color32) {
    let center_x = rect.center().x;
    let stroke = Stroke::new(1.7, color);
    let top = rect.top() + 7.0;
    let bottom = rect.top() + 22.0;
    painter.line_segment(
        [Pos2::new(center_x, top), Pos2::new(center_x, bottom)],
        stroke,
    );
    painter.line_segment(
        [
            Pos2::new(center_x - 4.0, bottom - 4.5),
            Pos2::new(center_x, bottom),
        ],
        stroke,
    );
    painter.line_segment(
        [
            Pos2::new(center_x + 4.0, bottom - 4.5),
            Pos2::new(center_x, bottom),
        ],
        stroke,
    );
    let tray_y = rect.bottom() - 7.0;
    painter.line_segment(
        [
            Pos2::new(rect.left() + 8.0, tray_y - 3.0),
            Pos2::new(rect.left() + 8.0, tray_y),
        ],
        stroke,
    );
    painter.line_segment(
        [
            Pos2::new(rect.left() + 8.0, tray_y),
            Pos2::new(rect.right() - 8.0, tray_y),
        ],
        stroke,
    );
    painter.line_segment(
        [
            Pos2::new(rect.right() - 8.0, tray_y),
            Pos2::new(rect.right() - 8.0, tray_y - 3.0),
        ],
        stroke,
    );
}

fn divider(ui: &mut Ui) {
    let (rect, _) = ui.allocate_exact_size(Vec2::new(ui.available_width(), 1.0), Sense::hover());
    ui.painter()
        .rect_filled(rect, 0.0, c(255, 255, 255, 26));
}

fn wrapped_label(ui: &mut Ui, text: &str, size: f32, semibold: bool, color: Color32) {
    let font = if semibold {
        font_semi(size)
    } else {
        font_regular(size)
    };
    ui.add(
        egui::Label::new(RichText::new(text).font(font).color(color)).wrap(),
    );
}

fn remaining_column(ui: &mut Ui, add: impl FnOnce(&mut Ui)) {
    let width = ui.available_width();
    ui.allocate_ui_with_layout(Vec2::new(width, 0.0), Layout::top_down(Align::Min), |ui| {
        ui.set_width(width);
        add(ui);
    });
}

fn bullet_row(ui: &mut Ui, text: &str, color: Color32, size: f32) {
    ui.horizontal_top(|ui| {
        let (rect, _) = ui.allocate_exact_size(Vec2::new(10.0, 18.0), Sense::hover());
        ui.painter().circle_filled(
            Pos2::new(rect.center().x, rect.top() + 7.5),
            2.0,
            color.gamma_multiply(0.75),
        );
        remaining_column(ui, |ui| {
            wrapped_label(ui, text, size, false, color);
        });
    });
}

// --------------------------------------------------------------------- draw

pub fn draw(app: &mut InstallerApp, ui: &mut Ui) {
    let root_rect = ui.max_rect();
    paint_background(ui, app, root_rect);

    nav_footer(ui, app);

    egui::CentralPanel::no_frame().show(ui, |ui| {
        let panel_rect = ui.max_rect();
        let outer = ((panel_rect.width() - CONTENT_WIDTH) * 0.5).max(SIDE_MARGIN);
        let content_width = (panel_rect.width() - outer * 2.0).clamp(240.0, CONTENT_WIDTH);
        let content_rect = Rect::from_min_size(
            Pos2::new(panel_rect.left() + outer, panel_rect.top() + TOP_MARGIN),
            Vec2::new(
                content_width,
                (panel_rect.height() - TOP_MARGIN).max(0.0),
            ),
        );
        ui.scope_builder(
            egui::UiBuilder::new()
                .max_rect(content_rect)
                .layout(Layout::top_down(Align::Min)),
            |ui| {
                ui.set_width(content_width);
                header(ui, app);
                ui.add_space(16.0);
                top_status(ui, app);
                ui.add_space(14.0);
                stepper(ui, app);
                ui.add_space(16.0);
                match app.step {
                    WizardStep::Prepare => step_prepare(ui, app),
                    WizardStep::Connect => step_connect(ui, app),
                    WizardStep::Install => step_install(ui, app),
                    WizardStep::Done => step_done(ui, app),
                }
            },
        );
    });

    draw_drop_overlay(ui, app, root_rect);
}

fn paint_background(ui: &mut Ui, app: &InstallerApp, rect: Rect) {
    let painter = ui.painter();
    if let Some(texture) = &app.background {
        let tex = texture.resolution_vec2();
        let rect_aspect = rect.width() / rect.height().max(1.0);
        let tex_aspect = tex.x / tex.y.max(1.0);
        let mut uv = Rect::from_min_max(Pos2::new(0.0, 0.0), Pos2::new(1.0, 1.0));
        if rect_aspect > tex_aspect {
            let frac = tex_aspect / rect_aspect;
            let pad = (1.0 - frac) * 0.5;
            uv.min.y = pad;
            uv.max.y = 1.0 - pad;
        } else {
            let frac = rect_aspect / tex_aspect;
            let pad = (1.0 - frac) * 0.5;
            uv.min.x = pad;
            uv.max.x = 1.0 - pad;
        }
        painter.image(texture.id(), rect, uv, Color32::WHITE);
    } else {
        painter.rect_filled(rect, 0.0, SURFACE_DEEP);
        painter.circle_filled(
            Pos2::new(rect.left() + rect.width() * 0.18, rect.top() + rect.height() * 0.18),
            rect.width() * 0.35,
            c(70, 120, 255, 50),
        );
        painter.circle_filled(
            Pos2::new(rect.left() + rect.width() * 0.85, rect.top() + rect.height() * 0.30),
            rect.width() * 0.32,
            c(170, 80, 230, 45),
        );
    }
    painter.rect_filled(rect, 0.0, Color32::from_black_alpha(24));
}

fn draw_drop_overlay(ui: &mut Ui, app: &InstallerApp, rect: Rect) {
    let hovering = ui.ctx().input(|input| !input.raw.hovered_files.is_empty());
    if !hovering || app.is_working() {
        return;
    }
    let painter = ui.painter();
    painter.rect_filled(rect, 0.0, Color32::from_black_alpha(185));
    let panel = Rect::from_center_size(rect.center(), Vec2::new(460.0, 190.0));
    painter.rect_filled(panel, CornerRadius::same(24), c(17, 24, 39, 242));
    painter.rect_stroke(
        panel,
        CornerRadius::same(24),
        Stroke::new(1.5, c(96, 188, 255, 120)),
        StrokeKind::Inside,
    );
    draw_apk_icon(
        painter,
        Rect::from_center_size(
            Pos2::new(panel.center().x, panel.center().y - 42.0),
            Vec2::new(44.0, 38.0),
        ),
        CYAN,
    );
    painter.text(
        Pos2::new(panel.center().x, panel.center().y),
        Align2::CENTER_CENTER,
        "Drop the APK to use it",
        font_semi(19.0),
        TEXT,
    );
    painter.text(
        Pos2::new(panel.center().x, panel.center().y + 30.0),
        Align2::CENTER_CENTER,
        "Release the file anywhere on this window",
        font_regular(12.5),
        muted(),
    );
}

fn header(ui: &mut Ui, app: &InstallerApp) {
    ui.horizontal(|ui| {
        egui::Frame::new()
            .fill(c(24, 32, 51, 200))
            .stroke(Stroke::new(1.0, c(96, 188, 255, 58)))
            .corner_radius(13)
            .inner_margin(Margin::same(7))
            .show(ui, |ui| {
                if let Some(icon) = &app.icon {
                    ui.add(
                        egui::Image::new((icon.id(), Vec2::splat(24.0)))
                            .fit_to_exact_size(Vec2::splat(24.0)),
                    );
                }
            });
        ui.add_space(9.0);
        ui.vertical(|ui| {
            ui.spacing_mut().item_spacing.y = 0.0;
            ui.label(RichText::new("Lunar").font(font_semi(17.0)).color(TEXT));
            ui.label(
                RichText::new("Launcher + Keyboard for Android TV")
                    .font(font_medium(11.0))
                    .color(faint()),
            );
        });
    });
}

#[derive(Clone, Copy)]
enum BandIcon {
    Spinner,
    Check,
    Warn,
    Error,
    Dot,
    Home,
    Device,
    Apk,
}

struct BandStatus {
    title: String,
    subtitle: String,
    icon: BandIcon,
    tint: Color32,
    progress: Option<f32>,
}

fn current_band_status(app: &InstallerApp) -> BandStatus {
    match app.step {
        WizardStep::Prepare => BandStatus {
            title: "Prepare your Android box".to_string(),
            subtitle: "Turn on network debugging on your Android box and note its IP address — then continue.".to_string(),
            icon: BandIcon::Home,
            tint: CYAN,
            progress: None,
        },
        WizardStep::Connect => {
            if app.phase == Phase::Maintenance {
                let title = match app.maintenance_action {
                    Some(MaintenanceAction::Uninstall) => "Uninstalling Lunar Launcher…".to_string(),
                    Some(MaintenanceAction::RestoreHome) => "Restoring a backup Home launcher…".to_string(),
                    None => "Working on the Android box…".to_string(),
                };
                BandStatus {
                    title,
                    subtitle: "A backup Home launcher is enabled and selected before anything is removed, so the screen never goes blank.".to_string(),
                    icon: BandIcon::Spinner,
                    tint: CYAN,
                    progress: None,
                }
            } else if app.phase == Phase::Connecting {
                BandStatus {
                    title: format!("Connecting to {}…", app.target.trim()),
                    subtitle: "Accept the Allow debugging prompt on the Android box with its remote, then tick Always allow from this computer.".to_string(),
                    icon: BandIcon::Spinner,
                    tint: AMBER,
                    progress: None,
                }
            } else if let (Some(device), Some(host)) = (&app.device, &app.host) {
                let mut meta = vec![host.clone()];
                if !device.android_version.is_empty() {
                    meta.push(format!("Android {}", device.android_version));
                }
                meta.push(format!("API {}", device.sdk));
                if !device.abi.is_empty() {
                    meta.push(device.abi.clone());
                }
                BandStatus {
                    title: format!("Connected to {}", device_label(device)),
                    subtitle: meta.join(" · "),
                    icon: BandIcon::Check,
                    tint: GREEN,
                    progress: None,
                }
            } else if app.scanning {
                BandStatus {
                    title: "Looking for your Android box…".to_string(),
                    subtitle: "Scanning your home network for an Android box with network debugging enabled.".to_string(),
                    icon: BandIcon::Spinner,
                    tint: AMBER,
                    progress: None,
                }
            } else if let Some(scan) = &app.scan {
                if scan.hosts.is_empty() {
                    BandStatus {
                        title: "No device found yet".to_string(),
                        subtitle: "Check Network debugging on the Android box or enter its IP address below.".to_string(),
                        icon: BandIcon::Dot,
                        tint: AMBER,
                        progress: None,
                    }
                } else if scan.hosts.len() == 1 {
                    BandStatus {
                        title: format!("Found {}", scan.hosts[0]),
                        subtitle: "Select it below and click Connect.".to_string(),
                        icon: BandIcon::Device,
                        tint: GREEN,
                        progress: None,
                    }
                } else {
                    BandStatus {
                        title: format!("Found {} devices", scan.hosts.len()),
                        subtitle: "Pick your device below and click Connect.".to_string(),
                        icon: BandIcon::Device,
                        tint: GREEN,
                        progress: None,
                    }
                }
            } else {
                BandStatus {
                    title: "Connect your Android box".to_string(),
                    subtitle: "Find your Android box on the home network or enter its IP address.".to_string(),
                    icon: BandIcon::Dot,
                    tint: BLUE,
                    progress: None,
                }
            }
        }
        WizardStep::Install => {
            if app.phase == Phase::Installing {
                let active = app
                    .stages
                    .iter()
                    .find(|stage| stage.status == StageUiStatus::Active);
                let title = app.progress_title().to_string();
                let subtitle = active
                    .and_then(|stage| stage.detail.clone())
                    .filter(|detail| !detail.is_empty())
                    .unwrap_or_else(|| {
                        "Keep the Android box on and connected to the network until Lunar Launcher opens.".to_string()
                    });
                BandStatus {
                    title,
                    subtitle,
                    icon: BandIcon::Spinner,
                    tint: CYAN,
                    progress: Some(app.overall_progress.clamp(0.0, 1.0)),
                }
            } else if let Some(failure) = &app.install_error {
                BandStatus {
                    title: "Install failed".to_string(),
                    subtitle: failure.message.clone(),
                    icon: BandIcon::Error,
                    tint: RED,
                    progress: None,
                }
            } else if let Some(local) = &app.local_apk {
                BandStatus {
                    title: "Ready to install".to_string(),
                    subtitle: format!("{} · {}", local.name, format_bytes(local.size)),
                    icon: BandIcon::Apk,
                    tint: GREEN,
                    progress: None,
                }
            } else if app.release_status == ReleaseStatus::Ready {
                if let Some(release) = &app.release {
                    BandStatus {
                        title: "Ready to install".to_string(),
                        subtitle: format!("Lunar Launcher {} · latest GitHub release", release.tag),
                        icon: BandIcon::Apk,
                        tint: GREEN,
                        progress: None,
                    }
                } else {
                    BandStatus {
                        title: "Choose a build".to_string(),
                        subtitle: "Pick a release or a local APK below.".to_string(),
                        icon: BandIcon::Warn,
                        tint: AMBER,
                        progress: None,
                    }
                }
            } else if app.release_status == ReleaseStatus::Loading {
                BandStatus {
                    title: "Checking for the latest release…".to_string(),
                    subtitle: "Looking up Lunar Launcher on GitHub. You can also drop a local APK below.".to_string(),
                    icon: BandIcon::Spinner,
                    tint: BLUE,
                    progress: None,
                }
            } else {
                BandStatus {
                    title: "Choose a build".to_string(),
                    subtitle: "No GitHub release is available right now — use a local APK below.".to_string(),
                    icon: BandIcon::Warn,
                    tint: AMBER,
                    progress: None,
                }
            }
        }
        WizardStep::Done => {
            if let Some(report) = &app.result {
                let has_warnings = !report.warnings.is_empty();
                let version = if report.version.is_empty() {
                    String::new()
                } else {
                    format!(" {}", report.version)
                };
                BandStatus {
                    title: format!("Lunar Launcher{version} is installed"),
                    subtitle: if has_warnings {
                        "Installed with a few finishing notes for your Android box.".to_string()
                    } else if report.launch.requested {
                        "Lunar Launcher should be open on your Android box now. Press Home on the remote to come back to it anytime.".to_string()
                    } else {
                        "All done — open Lunar Launcher from your Android box's apps anytime.".to_string()
                    },
                    icon: if has_warnings {
                        BandIcon::Warn
                    } else {
                        BandIcon::Check
                    },
                    tint: if has_warnings { AMBER } else { GREEN },
                    progress: None,
                }
            } else {
                BandStatus {
                    title: "Install complete".to_string(),
                    subtitle: "Lunar Launcher is ready on your Android box.".to_string(),
                    icon: BandIcon::Check,
                    tint: GREEN,
                    progress: None,
                }
            }
        }
    }
}

fn draw_band_icon(ui: &mut Ui, icon: BandIcon, tint: Color32, time: f64) {
    let (rect, _) = ui.allocate_exact_size(Vec2::splat(44.0), Sense::hover());
    let painter = ui.painter();
    let center = rect.center();
    painter.circle_filled(
        center,
        20.0,
        Color32::from_rgba_unmultiplied(tint.r(), tint.g(), tint.b(), 28),
    );
    painter.circle_stroke(
        center,
        20.0,
        Stroke::new(
            1.0,
            Color32::from_rgba_unmultiplied(tint.r(), tint.g(), tint.b(), 88),
        ),
    );
    match icon {
        BandIcon::Spinner => draw_spinner(painter, center, 9.0, time, tint),
        BandIcon::Check => draw_check(painter, center, 13.0, tint),
        BandIcon::Warn => {
            painter.text(center, Align2::CENTER_CENTER, "!", font_semi(17.0), tint);
        }
        BandIcon::Error => {
            let r = 4.2;
            let stroke = Stroke::new(2.0, tint);
            painter.line_segment(
                [
                    Pos2::new(center.x - r, center.y - r),
                    Pos2::new(center.x + r, center.y + r),
                ],
                stroke,
            );
            painter.line_segment(
                [
                    Pos2::new(center.x + r, center.y - r),
                    Pos2::new(center.x - r, center.y + r),
                ],
                stroke,
            );
        }
        BandIcon::Dot => {
            painter.circle_filled(center, 4.5, tint);
        }
        BandIcon::Home => draw_home_icon(painter, center, tint),
        BandIcon::Device => draw_box_icon(painter, center, tint),
        BandIcon::Apk => draw_apk_icon(painter, rect.shrink(11.0), tint),
    }
}

fn top_status(ui: &mut Ui, app: &InstallerApp) {
    let status = current_band_status(app);
    let time = ui.ctx().input(|input| input.time);
    egui::Frame::new()
        .fill(c(17, 24, 39, 205))
        .stroke(Stroke::new(1.0, c(96, 188, 255, 58)))
        .corner_radius(20)
        .inner_margin(Margin::symmetric(18, 15))
        .shadow(egui::epaint::Shadow {
            offset: [0, 10],
            blur: 26,
            spread: 0,
            color: Color32::from_black_alpha(100),
        })
        .show(ui, |ui| {
            ui.set_width(ui.available_width());
            ui.horizontal(|ui| {
                draw_band_icon(ui, status.icon, status.tint, time);
                ui.add_space(6.0);
                let right_width = if status.progress.is_some() { 58.0 } else { 0.0 };
                let text_width = (ui.available_width() - right_width - 4.0).max(120.0);
                ui.allocate_ui_with_layout(
                    Vec2::new(text_width, 0.0),
                    Layout::top_down(Align::Min),
                    |ui| {
                        ui.set_width(text_width);
                        ui.spacing_mut().item_spacing.y = 3.0;
                        ui.label(
                            RichText::new(&status.title)
                                .font(font_semi(17.5))
                                .color(TEXT),
                        );
                        wrapped_label(ui, &status.subtitle, 12.0, false, muted());
                    },
                );
                if let Some(fraction) = status.progress {
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        ui.label(
                            RichText::new(format_percent(fraction))
                                .font(font_medium(12.5))
                                .color(c(220, 236, 255, 220)),
                        );
                    });
                }
            });
            if let Some(fraction) = status.progress {
                ui.add_space(9.0);
                let (track, _) = ui.allocate_exact_size(
                    Vec2::new(ui.available_width(), 6.0),
                    Sense::hover(),
                );
                ui.painter()
                    .rect_filled(track, CornerRadius::same(3), c(255, 255, 255, 24));
                let fraction = fraction.clamp(0.0, 1.0);
                if fraction > 0.0 {
                    let filled = Rect::from_min_size(
                        track.min,
                        Vec2::new((track.width() * fraction).max(3.0), track.height()),
                    );
                    ui.painter()
                        .rect_filled(filled, CornerRadius::same(3), CYAN);
                }
            }
        });
}

fn stepper(ui: &mut Ui, app: &InstallerApp) {
    let steps = ["Prepare", "Connect", "Install", "Done"];
    let current = match app.step {
        WizardStep::Prepare => 0,
        WizardStep::Connect => 1,
        WizardStep::Install => 2,
        WizardStep::Done => 3,
    };
    ui.horizontal(|ui| {
        ui.spacing_mut().item_spacing.x = 6.0;
        for (index, step) in steps.iter().enumerate() {
            if index > 0 {
                let (rect, _) = ui.allocate_exact_size(Vec2::new(18.0, 1.0), Sense::hover());
                let color = if index <= current {
                    c(96, 188, 255, 120)
                } else {
                    c(255, 255, 255, 28)
                };
                ui.painter().rect_filled(rect, 0.0, color);
            }
            let done = index < current;
            let active_step = index == current;
            let (rect, _) = ui.allocate_exact_size(Vec2::splat(25.0), Sense::hover());
            let painter = ui.painter();
            if done {
                painter.circle_filled(rect.center(), 12.5, c(64, 196, 255, 34));
                painter.circle_stroke(
                    rect.center(),
                    12.5,
                    Stroke::new(1.0, c(64, 196, 255, 95)),
                );
                draw_check(painter, rect.center(), 11.0, CYAN);
                ui.label(
                    RichText::new(*step)
                        .font(font_medium(12.0))
                        .color(c(220, 236, 255, 200)),
                );
            } else if active_step {
                painter.circle_filled(rect.center(), 12.5, c(243, 247, 255, 255));
                painter.text(
                    rect.center(),
                    Align2::CENTER_CENTER,
                    format!("{}", index + 1),
                    font_semi(11.0),
                    DARK_INK,
                );
                ui.label(RichText::new(*step).font(font_medium(12.0)).color(TEXT));
            } else {
                painter.circle_filled(rect.center(), 12.5, c(255, 255, 255, 12));
                painter.circle_stroke(
                    rect.center(),
                    12.5,
                    Stroke::new(1.0, c(255, 255, 255, 42)),
                );
                painter.text(
                    rect.center(),
                    Align2::CENTER_CENTER,
                    format!("{}", index + 1),
                    font_semi(11.0),
                    muted(),
                );
                ui.label(
                    RichText::new(*step)
                        .font(font_medium(12.0))
                        .color(c(184, 192, 204, 120)),
                );
            }
            ui.add_space(4.0);
        }
    });
}

fn step_card(ui: &mut Ui, add: impl FnOnce(&mut Ui)) {
    // Only the active step scrolls, and only if the window is too short to show it.
    let max_height = (ui.available_height() - 14.0).max(120.0);
    egui::ScrollArea::vertical()
        .max_height(max_height)
        .auto_shrink([false, false])
        .show(ui, |ui| {
            glass_frame().show(ui, |ui| {
                ui.set_width(ui.available_width());
                add(ui);
            });
        });
}

fn step_prepare(ui: &mut Ui, app: &InstallerApp) {
    let _ = app;
    step_card(ui, |ui| {
        let steps: [(&str, &str); 3] = [
            (
                "Turn on Developer options",
                "Settings → Device Preferences → About → select Build seven times. On Google TV: Settings → System → About → Android TV OS build.",
            ),
            (
                "Enable network debugging",
                "Settings → Device Preferences → Developer options → turn on USB debugging and Network debugging.",
            ),
            (
                "Note its IP address",
                "The IP address is shown right in the Network debugging screen (or under Settings → Device Preferences → About → Status). Keep the Android box and this computer on the same home network.",
            ),
        ];
        for (index, (title, body)) in steps.iter().enumerate() {
            ui.horizontal_top(|ui| {
                let (rect, _) = ui.allocate_exact_size(Vec2::splat(22.0), Sense::hover());
                let painter = ui.painter();
                painter.circle_filled(rect.center(), 11.0, c(24, 32, 51, 200));
                painter.circle_stroke(
                    rect.center(),
                    11.0,
                    Stroke::new(1.0, c(96, 188, 255, 64)),
                );
                painter.text(
                    rect.center(),
                    Align2::CENTER_CENTER,
                    format!("{}", index + 1),
                    font_semi(10.8),
                    c(220, 236, 255, 230),
                );
                ui.add_space(2.0);
                remaining_column(ui, |ui| {
                    ui.add_space(1.0);
                    ui.label(RichText::new(*title).font(font_semi(13.5)).color(TEXT));
                    ui.add_space(1.0);
                    wrapped_label(ui, body, 12.1, false, muted());
                });
            });
            ui.add_space(6.0);
        }

        notice_frame(NoticeKind::Warn).show(ui, |ui| {
            wrapped_label(
                ui,
                "The first time you connect, the Android box shows an Allow debugging prompt. Choose Allow with its remote and tick Always allow from this computer.",
                12.1,
                false,
                notice_text_color(NoticeKind::Warn),
            );
        });

        ui.add_space(6.0);
        egui::CollapsingHeader::new(
            RichText::new("Troubleshooting & supported devices")
                .font(font_regular(12.0))
                .color(muted()),
        )
        .default_open(false)
        .show(ui, |ui| {
            let bullets = [
                "Nothing found in the scan: make sure both devices are on the same LAN (not a guest network), turn Network debugging off and on, disable any VPN on this computer, and try entering the IP manually.",
                "The box reports “No ADB devices”: toggle Network debugging in Developer options again, then scan. Some networks block device-to-device traffic (AP isolation).",
                "Other Android TVs: use the APK installation method.",
                "Requirements: Android 10 (API 29) or newer. No root needed.",
            ];
            for bullet in bullets {
                bullet_row(ui, bullet, muted(), 11.7);
                ui.add_space(2.0);
            }
        });
    });
}

fn step_connect(ui: &mut Ui, app: &mut InstallerApp) {
    let connected = app.device.is_some() && app.host.is_some();
    let connecting = app.phase == Phase::Connecting;
    let installing = app.is_working();
    let scanning = app.scanning;
    step_card(ui, |ui| {

        let interfaces: Vec<String> = app
            .scan
            .as_ref()
            .map(|scan| scan.interfaces.iter().map(|i| i.address.clone()).collect())
            .unwrap_or_default();
        let base = if interfaces.is_empty() {
            "This computer's network address is unknown".to_string()
        } else {
            format!("This computer: {}", interfaces.join(", "))
        };
        let summary = if scanning {
            if interfaces.is_empty() {
                "Scanning your network for your Android box…".to_string()
            } else {
                format!("{base} · Scanning for your Android box…")
            }
        } else if let Some(scan) = &app.scan {
            if scan.hosts.is_empty() {
                format!("{base} · No devices found — check Network debugging or enter the IP below.")
            } else if scan.hosts.len() == 1 {
                format!("{base} · Found {}", scan.hosts[0])
            } else {
                format!("{base} · Found {} devices", scan.hosts.len())
            }
        } else {
            base
        };
        let time = ui.ctx().input(|input| input.time);
        ui.horizontal(|ui| {
            if scanning {
                let (rect, _) = ui.allocate_exact_size(Vec2::splat(14.0), Sense::hover());
                draw_spinner(ui.painter(), rect.center(), 6.0, time, TEXT);
                ui.add_space(2.0);
            }
            let label_width = (ui.available_width() - 104.0).max(120.0);
            ui.allocate_ui_with_layout(
                Vec2::new(label_width, 0.0),
                Layout::top_down(Align::Min),
                |ui| {
                    ui.set_width(label_width);
                    wrapped_label(ui, &summary, 12.0, false, muted());
                },
            );
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                if ghost_small(
                    ui,
                    if scanning { "Scanning…" } else { "Scan again" },
                    !scanning && !connecting && !installing && !connected,
                ) {
                    app.start_scan();
                }
            });
        });
        ui.add_space(4.0);

        if !connecting && !connected {
            let hosts = app
                .scan
                .as_ref()
                .map(|scan| scan.hosts.clone())
                .unwrap_or_default();
            if !hosts.is_empty() {
                let current_host = app
                    .target
                    .trim()
                    .rsplit_once(':')
                    .map(|(left, right)| {
                        if right.chars().all(|ch| ch.is_ascii_digit()) && !left.contains(':') {
                            left.to_string()
                        } else {
                            app.target.trim().to_string()
                        }
                    })
                    .unwrap_or_else(|| app.target.trim().to_string());
                ui.horizontal_wrapped(|ui| {
                    for host in &hosts {
                        let selected = current_host == *host;
                        if chip_button(ui, host, selected, !installing) {
                            app.target = host.clone();
                        }
                    }
                });
                ui.add_space(2.0);
            }
        }

        if connecting {
            let target_label = app.target.trim().to_string();
            inset_frame().show(ui, |ui| {
                ui.horizontal(|ui| {
                    let (rect, _) = ui.allocate_exact_size(Vec2::splat(22.0), Sense::hover());
                    let time = ui.ctx().input(|input| input.time);
                    draw_spinner(ui.painter(), rect.center(), 9.0, time, TEXT);
                    ui.add_space(4.0);
                    remaining_column(ui, |ui| {
                        ui.label(
                            RichText::new(format!("Connecting to {target_label}…"))
                                .font(font_semi(13.5))
                                .color(TEXT),
                        );
                        wrapped_label(
                            ui,
                            "If the Android box shows an Allow debugging prompt, choose Allow with its remote and tick Always allow from this computer.",
                            12.0,
                            false,
                            muted(),
                        );
                    });
                });
            });
            ui.add_space(6.0);
            if secondary_small(ui, "Cancel", true) {
                app.cancel_connect();
            }
        } else if let Some(device) = app.device.clone() {
            let host = app.host.clone().unwrap_or_default();
            let label = device_label(&device);
            let meta = format!(
                "Android {} · API {}{}",
                if device.android_version.is_empty() {
                    "?"
                } else {
                    &device.android_version
                },
                device.sdk,
                if device.abi.is_empty() {
                    String::new()
                } else {
                    format!(" · {}", device.abi)
                }
            );
            let lunar_text = if device.lunar_installed {
                format!(
                    "Lunar Launcher{} is already installed at {host} — installing will update it.",
                    device
                        .lunar_version
                        .as_ref()
                        .map(|v| format!(" {v}"))
                        .unwrap_or_default()
                )
            } else {
                format!("Lunar Launcher isn't installed yet · {host}")
            };
            inset_frame().show(ui, |ui| {
                ui.horizontal(|ui| {
                    let (rect, _) = ui.allocate_exact_size(Vec2::splat(42.0), Sense::hover());
                    ui.painter().rect_filled(
                        rect,
                        CornerRadius::same(12),
                        c(255, 255, 255, 18),
                    );
                    ui.painter().rect_stroke(
                        rect,
                        CornerRadius::same(12),
                        Stroke::new(1.0, c(255, 255, 255, 30)),
                        StrokeKind::Inside,
                    );
                    draw_tv(ui.painter(), rect.shrink(8.0), c(236, 243, 255, 210));
                    ui.add_space(4.0);
                    let button_width = 96.0;
                    let col_width = (ui.available_width() - button_width - 8.0).max(100.0);
                    ui.allocate_ui_with_layout(
                        Vec2::new(col_width, 0.0),
                        Layout::top_down(Align::Min),
                        |ui| {
                            ui.set_width(col_width);
                            ui.horizontal(|ui| {
                                ui.spacing_mut().item_spacing.x = 6.0;
                                wrapped_label(ui, &label, 14.0, true, TEXT);
                                if device.is_tv {
                                    badge(ui, "ANDROID BOX", GREEN);
                                } else {
                                    badge(ui, "ANDROID DEVICE", AMBER);
                                }
                            });
                            wrapped_label(ui, &meta, 12.0, false, muted());
                            let color = if device.lunar_installed { BLUE } else { muted() };
                            wrapped_label(ui, &lunar_text, 12.0, false, color);
                        },
                    );
                    ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                        if ghost_small(ui, "Disconnect", !installing) {
                            app.disconnect();
                        }
                    });
                });
            });
            ui.add_space(6.0);
            if !can_install_on(device.sdk) {
                notice_frame(NoticeKind::Warn).show(ui, |ui| {
                    wrapped_label(
                        ui,
                        &format!(
                            "Not supported: Lunar Launcher needs Android 10 (API 29) or newer. This device reports Android {} (API {}).",
                            if device.android_version.is_empty() { "?" } else { &device.android_version },
                            device.sdk
                        ),
                        12.0,
                        false,
                        notice_text_color(NoticeKind::Warn),
                    );
                });
            } else if !device.is_tv {
                notice_frame(NoticeKind::Warn).show(ui, |ui| {
                    wrapped_label(
                        ui,
                        "This device doesn't identify itself as an Android TV device. Lunar Launcher is designed for Android TV boxes and may behave unexpectedly on a phone, emulator, or tablet.",
                        12.0,
                        false,
                        notice_text_color(NoticeKind::Warn),
                    );
                });
            }
        } else {
            ui.add_space(2.0);
            ui.label(
                RichText::new("DEVICE ADDRESS")
                    .font(font_semi(10.5))
                    .color(c(184, 192, 204, 135)),
            );
            let mut connect_clicked = false;
            let mut enter_pressed = false;
            ui.horizontal(|ui| {
                let button_width = 138.0;
                let input_width = (ui.available_width() - button_width - 9.0).max(120.0);
                let edit_frame = egui::Frame::new()
                    .fill(c(10, 15, 30, 190))
                    .stroke(Stroke::new(1.0, c(96, 188, 255, 52)))
                    .corner_radius(12)
                    .inner_margin(Margin::symmetric(12, 8));
                let response = ui.add_sized(
                    Vec2::new(input_width, 40.0),
                    egui::TextEdit::singleline(&mut app.target)
                        .hint_text(RichText::new("Enter Android box IP address").color(faint()))
                        .font(font_regular(14.0))
                        .frame(edit_frame)
                        .desired_width(input_width),
                );
                enter_pressed = response.lost_focus()
                    && ui.input(|input| input.key_pressed(egui::Key::Enter));
                connect_clicked = button_sized(
                    ui,
                    "Connect",
                    BtnKind::Primary,
                    !connecting && !installing,
                    Some(button_width),
                    Some(40.0),
                );
            });
            if connect_clicked || enter_pressed {
                app.connect();
            }
            ui.add_space(2.0);
            wrapped_label(
                ui,
                "Enter the IP address from the Android box's network settings, or pick a found device above.",
                11.8,
                false,
                faint(),
            );
        }

        if connected && !connecting {
            maintenance_controls(ui, app);
        }

        if let Some(error) = app.connect_error.clone() {
            ui.add_space(6.0);
            notice_frame(NoticeKind::Error).show(ui, |ui| {
                wrapped_label(
                    ui,
                    &error,
                    12.2,
                    false,
                    notice_text_color(NoticeKind::Error),
                );
            });
        }
    });
}

fn maintenance_controls(ui: &mut Ui, app: &mut InstallerApp) {
    let working = app.phase == Phase::Maintenance;
    let lunar_installed = app
        .device
        .as_ref()
        .map(|device| device.lunar_installed)
        .unwrap_or(false);

    if working {
        ui.add_space(8.0);
        inset_frame().show(ui, |ui| {
            ui.horizontal(|ui| {
                let (rect, _) = ui.allocate_exact_size(Vec2::splat(18.0), Sense::hover());
                let time = ui.ctx().input(|input| input.time);
                draw_spinner(ui.painter(), rect.center(), 7.0, time, TEXT);
                ui.add_space(2.0);
                let label = match app.maintenance_action {
                    Some(MaintenanceAction::Uninstall) => {
                        "Switching Home first, then uninstalling Lunar Launcher…"
                    }
                    Some(MaintenanceAction::RestoreHome) => "Enabling and selecting a backup Home launcher…",
                    None => "Working on the Android box…",
                };
                wrapped_label(ui, label, 12.5, false, muted());
            });
        });
        log_section(ui, app);
        return;
    }

    ui.add_space(8.0);
    if lunar_installed {
        if app.uninstall_confirm {
            notice_frame(NoticeKind::Warn).show(ui, |ui| {
                ui.set_width(ui.available_width());
                wrapped_label(
                    ui,
                    "Uninstall Lunar Launcher?",
                    13.0,
                    true,
                    notice_text_color(NoticeKind::Warn),
                );
                wrapped_label(
                    ui,
                    "A backup Home launcher (Projectivy or Android TV Home) is enabled and selected first so the screen never goes blank, then Lunar Launcher is removed. Lunar Keyboard stays installed.",
                    11.9,
                    false,
                    notice_text_color(NoticeKind::Warn),
                );
                ui.add_space(4.0);
                ui.horizontal(|ui| {
                    if secondary_small(ui, "Cancel", true) {
                        app.uninstall_confirm = false;
                    }
                    if button_sized(
                        ui,
                        "Uninstall and restore Home",
                        BtnKind::Primary,
                        app.uninstall_available(),
                        None,
                        Some(30.0),
                    ) {
                        app.start_uninstall();
                    }
                });
            });
        } else {
            ui.horizontal(|ui| {
                if secondary_small(ui, "Uninstall Lunar Launcher", app.uninstall_available()) {
                    app.maintenance_outcome = None;
                    app.maintenance_error = None;
                    app.uninstall_confirm = true;
                }
                wrapped_label(
                    ui,
                    "Switches Home to a backup launcher first, so the box never lands on a black screen.",
                    11.5,
                    false,
                    faint(),
                );
            });
        }
    } else {
        ui.horizontal(|ui| {
            if secondary_small(ui, "Restore Home launcher", app.restore_home_available()) {
                app.maintenance_outcome = None;
                app.maintenance_error = None;
                app.start_restore_home();
            }
            wrapped_label(
                ui,
                "Fixes a blank screen by enabling and selecting another installed launcher.",
                11.5,
                false,
                faint(),
            );
        });
    }

    if let Some(failure) = app.maintenance_error.clone() {
        ui.add_space(6.0);
        notice_frame(NoticeKind::Error).show(ui, |ui| {
            ui.set_width(ui.available_width());
            wrapped_label(ui, &failure.message, 12.2, false, notice_text_color(NoticeKind::Error));
            if let Some(detail) = &failure.output {
                if !detail.trim().is_empty() {
                    wrapped_label(
                        ui,
                        detail.trim(),
                        11.2,
                        false,
                        c(255, 200, 204, 190),
                    );
                }
            }
        });
        ui.add_space(4.0);
        log_section(ui, app);
    }

    if let Some(outcome) = app.maintenance_outcome.clone() {
        ui.add_space(6.0);
        notice_frame(NoticeKind::Ok).show(ui, |ui| {
            ui.set_width(ui.available_width());
            let text_color = notice_text_color(NoticeKind::Ok);
            match outcome {
                MaintenanceOutcome::Uninstalled(report) => {
                    let fallback_name = launcher_display_name(&report.home.fallback_package);
                    wrapped_label(ui, "Lunar Launcher uninstalled", 13.0, true, text_color);
                    wrapped_label(
                        ui,
                        &format!(
                            "Home is now {fallback_name} ({}). Press Home on the remote to open it.",
                            report.home.fallback_component
                        ),
                        12.0,
                        false,
                        text_color,
                    );
                    if let Some(enabled) = &report.home.enabled_package {
                        wrapped_label(
                            ui,
                            &format!(
                                "{} was enabled as the backup Home launcher.",
                                launcher_display_name(enabled)
                            ),
                            11.5,
                            false,
                            text_color,
                        );
                    }
                    for warning in &report.warnings {
                        bullet_row(ui, warning, text_color, 11.5);
                    }
                }
                MaintenanceOutcome::HomeRestored(report) => {
                    let fallback_name = launcher_display_name(&report.fallback_package);
                    wrapped_label(ui, "Home restored", 13.0, true, text_color);
                    wrapped_label(
                        ui,
                        &format!(
                            "Home is now {fallback_name} ({}). Press Home on the remote to open it.",
                            report.fallback_component
                        ),
                        12.0,
                        false,
                        text_color,
                    );
                    if let Some(enabled) = &report.enabled_package {
                        wrapped_label(
                            ui,
                            &format!(
                                "{} was enabled as the backup Home launcher.",
                                launcher_display_name(enabled)
                            ),
                            11.5,
                            false,
                            text_color,
                        );
                    }
                }
            }
        });
        ui.add_space(4.0);
        log_section(ui, app);
    }
}

fn step_install(ui: &mut Ui, app: &mut InstallerApp) {
    let installing = app.phase == Phase::Installing;
    step_card(ui, |ui| {
        if installing {
            progress_card(ui, app);
            ui.add_space(8.0);
            ui.vertical_centered(|ui| {
                wrapped_label(
                    ui,
                    "Keep the Android box on and connected to the network until Lunar Launcher opens.",
                    11.5,
                    false,
                    faint(),
                );
            });
            return;
        }

        // Build card
        if let Some(local) = app.local_apk.clone() {
            let release_ready = app.release.is_some() && app.release_status == ReleaseStatus::Ready;
            inset_frame().show(ui, |ui| {
                ui.horizontal(|ui| {
                    let (rect, _) = ui.allocate_exact_size(Vec2::splat(40.0), Sense::hover());
                    ui.painter().rect_filled(
                        rect,
                        CornerRadius::same(12),
                        c(255, 255, 255, 20),
                    );
                    ui.painter().rect_stroke(
                        rect,
                        CornerRadius::same(12),
                        Stroke::new(1.0, c(255, 255, 255, 34)),
                        StrokeKind::Inside,
                    );
                    draw_apk_icon(ui.painter(), rect, TEXT);
                    ui.add_space(4.0);
                    let side_width = if release_ready { 120.0 } else { 0.0 };
                    let col_width = (ui.available_width() - side_width - 6.0).max(120.0);
                    ui.allocate_ui_with_layout(
                        Vec2::new(col_width, 0.0),
                        Layout::top_down(Align::Min),
                        |ui| {
                            ui.set_width(col_width);
                            ui.horizontal(|ui| {
                                ui.spacing_mut().item_spacing.x = 6.0;
                                wrapped_label(ui, &local.name, 14.0, true, TEXT);
                                badge(ui, "LOCAL APK", BLUE);
                            });
                            wrapped_label(
                                ui,
                                &format!(
                                    "{} · APK from this computer",
                                    format_bytes(local.size)
                                ),
                                12.0,
                                false,
                                muted(),
                            );
                            wrapped_label(
                                ui,
                                "Sent straight over your network to the Android box.",
                                11.5,
                                false,
                                faint(),
                            );
                        },
                    );
                    if release_ready {
                        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                            if ghost_small(ui, "Use latest release", !installing) {
                                app.clear_local_apk();
                            }
                        });
                    }
                });
            });
        } else {
            match app.release_status {
                ReleaseStatus::Loading => {
                    inset_frame().show(ui, |ui| {
                        ui.horizontal(|ui| {
                            let (rect, _) =
                                ui.allocate_exact_size(Vec2::splat(16.0), Sense::hover());
                            let time = ui.ctx().input(|input| input.time);
                            draw_spinner(ui.painter(), rect.center(), 6.5, time, TEXT);
                            ui.label(
                                RichText::new("Checking the latest Lunar Launcher release on GitHub…")
                                    .font(font_regular(12.5))
                                    .color(muted()),
                            );
                        });
                    });
                }
                ReleaseStatus::Ready => {
                    if let Some(release) = app.release.clone() {
                        inset_frame().show(ui, |ui| {
                            ui.horizontal(|ui| {
                                let (rect, _) =
                                    ui.allocate_exact_size(Vec2::splat(40.0), Sense::hover());
                                ui.painter().rect_filled(
                                    rect,
                                    CornerRadius::same(12),
                                    c(255, 255, 255, 20),
                                );
                                ui.painter().rect_stroke(
                                    rect,
                                    CornerRadius::same(12),
                                    Stroke::new(1.0, c(255, 255, 255, 34)),
                                    StrokeKind::Inside,
                                );
                                draw_apk_icon(ui.painter(), rect, TEXT);
                                ui.add_space(4.0);
                                let side_width = 106.0;
                                let col_width =
                                    (ui.available_width() - side_width - 6.0).max(100.0);
                                ui.allocate_ui_with_layout(
                                    Vec2::new(col_width, 0.0),
                                    Layout::top_down(Align::Min),
                                    |ui| {
                                        ui.set_width(col_width);
                                        ui.horizontal(|ui| {
                                            ui.spacing_mut().item_spacing.x = 6.0;
                                            wrapped_label(
                                                ui,
                                                &format!("Lunar Launcher {}", release.tag),
                                                14.0,
                                                true,
                                                TEXT,
                                            );
                                            badge(ui, "LATEST RELEASE", GREEN);
                                        });
                                        let mut meta = vec![release.name.clone()];
                                        if release.size > 0 {
                                            meta.push(format_bytes(release.size));
                                        }
                                        if release.sha256.is_some() {
                                            meta.push("SHA-256 published".to_string());
                                        }
                                        wrapped_label(
                                            ui,
                                            &meta.join(" · "),
                                            12.0,
                                            false,
                                            muted(),
                                        );
                                        wrapped_label(
                                            ui,
                                            "Downloaded from GitHub when you install and checked against the release digest.",
                                            11.5,
                                            false,
                                            faint(),
                                        );
                                    },
                                );
                                ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                                    if ghost_small(ui, "Release page", !installing) {
                                        let _ = open_url(&release.html_url);
                                    }
                                });
                            });
                        });
                    }
                }
                ReleaseStatus::Error => {
                    let error = app
                        .release_error
                        .clone()
                        .unwrap_or_else(|| "Couldn't check GitHub for releases.".to_string());
                    inset_frame().show(ui, |ui| {
                        ui.vertical_centered(|ui| {
                            ui.label(
                                RichText::new("No release available")
                                    .font(font_semi(13.5))
                                    .color(c(238, 238, 238, 230)),
                            );
                            wrapped_label(ui, &error, 12.0, false, muted());
                            ui.add_space(2.0);
                            if secondary_small(ui, "Open GitHub Releases", true) {
                                let _ = open_url(LAUNCHER_RELEASES_URL);
                            }
                        });
                    });
                }
            }
        }

        ui.add_space(6.0);
        let mut apply_local = false;
        let mut refresh = false;
        ui.horizontal(|ui| {
            let buttons_width = 188.0;
            let path_width = (ui.available_width() - buttons_width - 8.0).max(120.0);
            let edit_frame = egui::Frame::new()
                .fill(c(10, 15, 30, 165))
                .stroke(Stroke::new(1.0, c(96, 188, 255, 42)))
                .corner_radius(11)
                .inner_margin(Margin::symmetric(10, 7));
            let response = ui.add_sized(
                Vec2::new(path_width, 32.0),
                egui::TextEdit::singleline(&mut app.local_apk_input)
                    .hint_text(RichText::new("Local .apk path (optional)").color(faint()))
                    .font(font_regular(12.5))
                    .frame(edit_frame)
                    .desired_width(path_width),
            );
            let enter = response.lost_focus()
                && ui.input(|input| input.key_pressed(egui::Key::Enter));
            if secondary_small(ui, "Use APK", !installing) || enter {
                apply_local = true;
            }
            if ghost_small(
                ui,
                if app.release_in_flight {
                    "Checking…"
                } else {
                    "Refresh release"
                },
                !installing && !app.release_in_flight,
            ) {
                refresh = true;
            }
        });
        if apply_local {
            app.apply_local_apk_input();
        }
        if refresh {
            app.refresh_release();
        }
        wrapped_label(
            ui,
            "or drop an .apk anywhere on this window",
            11.3,
            false,
            faint(),
        );
        if let Some(error) = app.build_error.clone() {
            wrapped_label(ui, &error, 12.0, false, c(255, 179, 184, 255));
        }

        if app.options.set_keyboard {
            ui.add_space(6.0);
            inset_frame().show(ui, |ui| {
                ui.horizontal(|ui| {
                    let (rect, _) = ui.allocate_exact_size(Vec2::splat(32.0), Sense::hover());
                    ui.painter().rect_filled(
                        rect,
                        CornerRadius::same(10),
                        c(255, 255, 255, 18),
                    );
                    ui.painter().rect_stroke(
                        rect,
                        CornerRadius::same(10),
                        Stroke::new(1.0, c(255, 255, 255, 30)),
                        StrokeKind::Inside,
                    );
                    draw_apk_icon(ui.painter(), rect, TEXT);
                    ui.add_space(4.0);
                    let col_width = (ui.available_width() - 4.0).max(120.0);
                    ui.allocate_ui_with_layout(
                        Vec2::new(col_width, 0.0),
                        Layout::top_down(Align::Min),
                        |ui| {
                            ui.set_width(col_width);
                            if let Some(local) = &app.local_keyboard_apk {
                                ui.horizontal(|ui| {
                                    ui.spacing_mut().item_spacing.x = 6.0;
                                    wrapped_label(ui, &local.name, 12.5, true, TEXT);
                                    badge(ui, "LOCAL KEYBOARD APK", BLUE);
                                });
                                wrapped_label(
                                    ui,
                                    &format!("{} · from this computer", format_bytes(local.size)),
                                    11.5,
                                    false,
                                    muted(),
                                );
                            } else {
                                match app.keyboard_release_status {
                                    ReleaseStatus::Loading => {
                                        ui.horizontal(|ui| {
                                            let (spinner, _) = ui.allocate_exact_size(
                                                Vec2::splat(14.0),
                                                Sense::hover(),
                                            );
                                            let time = ui.ctx().input(|input| input.time);
                                            draw_spinner(
                                                ui.painter(),
                                                spinner.center(),
                                                5.5,
                                                time,
                                                TEXT,
                                            );
                                            wrapped_label(
                                                ui,
                                                "Checking the latest Lunar Keyboard release on GitHub…",
                                                12.0,
                                                false,
                                                muted(),
                                            );
                                        });
                                    }
                                    ReleaseStatus::Ready => {
                                        if let Some(release) = &app.keyboard_release {
                                            ui.horizontal(|ui| {
                                                ui.spacing_mut().item_spacing.x = 6.0;
                                                wrapped_label(
                                                    ui,
                                                    &format!("Lunar Keyboard {}", release.tag),
                                                    12.5,
                                                    true,
                                                    TEXT,
                                                );
                                                badge(ui, "OPTIONAL ADD-ON", GREEN);
                                            });
                                            let mut meta = vec![release.name.clone()];
                                            if release.size > 0 {
                                                meta.push(format_bytes(release.size));
                                            }
                                            if release.sha256.is_some() {
                                                meta.push("SHA-256 published".to_string());
                                            }
                                            wrapped_label(
                                                ui,
                                                &meta.join(" · "),
                                                11.5,
                                                false,
                                                muted(),
                                            );
                                        }
                                    }
                                    ReleaseStatus::Error => {
                                        wrapped_label(
                                            ui,
                                            "Lunar Keyboard release unavailable",
                                            12.5,
                                            true,
                                            c(255, 226, 185, 240),
                                        );
                                        let error = app
                                            .keyboard_release_error
                                            .clone()
                                            .unwrap_or_else(|| {
                                                "Couldn't check GitHub for releases.".to_string()
                                            });
                                        wrapped_label(ui, &error, 11.5, false, muted());
                                        ui.add_space(2.0);
                                        if secondary_small(
                                            ui,
                                            "Open Lunar Keyboard Releases",
                                            true,
                                        ) {
                                            let _ = open_url(KEYBOARD_RELEASES_URL);
                                        }
                                    }
                                }
                            }
                        },
                    );
                });
            });
        }

        ui.add_space(6.0);
        divider(ui);
        ui.add_space(6.0);

        // Options
        let enabled = !installing;
        option_row(
            ui,
            "opt-home",
            &mut app.options.set_home,
            "Make Lunar Launcher the Home app",
            "Pressing Home on the remote opens Lunar Launcher.",
            enabled,
        );
        option_row(
            ui,
            "opt-keyboard",
            &mut app.options.set_keyboard,
            "Install & enable Lunar Keyboard",
            "Downloads Lunar Keyboard from GitHub and makes it the active on-screen keyboard. You can change it later in Settings.",
            enabled,
        );
        option_row(
            ui,
            "opt-launch",
            &mut app.options.launch,
            "Open Lunar Launcher when finished",
            "Starts Lunar Launcher on the Android box as soon as the install is done.",
            enabled,
        );

        if app.install_error.is_some() {
            ui.add_space(8.0);
            result_banner(ui, app);
            ui.add_space(4.0);
            log_section(ui, app);
        }
    });
}

fn step_done(ui: &mut Ui, app: &mut InstallerApp) {
    step_card(ui, |ui| {
        let Some(report) = app.result.clone() else {
            wrapped_label(
                ui,
                "Lunar Launcher is ready on your Android box. Open it from the box's apps, or press Home on the remote if you set it as the launcher.",
                13.0,
                false,
                muted(),
            );
            return;
        };
        let has_warnings = !report.warnings.is_empty();

        if let Some(device) = &app.device {
            let host = app.host.clone().unwrap_or_default();
            inset_frame().show(ui, |ui| {
                ui.horizontal(|ui| {
                    let (rect, _) = ui.allocate_exact_size(Vec2::splat(28.0), Sense::hover());
                    draw_tv(ui.painter(), rect.shrink(3.0), c(220, 236, 255, 210));
                    ui.add_space(4.0);
                    let meta = format!(
                        "{} · {} · Android {} (API {})",
                        device_label(device),
                        host,
                        if device.android_version.is_empty() {
                            "?"
                        } else {
                            &device.android_version
                        },
                        device.sdk
                    );
                    wrapped_label(ui, &meta, 12.0, false, muted());
                });
            });
        }

        if has_warnings {
            ui.add_space(10.0);
            notice_frame(NoticeKind::Warn).show(ui, |ui| {
                ui.set_width(ui.available_width());
                let text_color = notice_text_color(NoticeKind::Warn);
                for warning in &report.warnings {
                    bullet_row(ui, warning, text_color, 12.0);
                    ui.add_space(2.0);
                }
            });
        }

        ui.add_space(10.0);
        divider(ui);
        ui.add_space(6.0);
        log_section(ui, app);
    });
}

fn option_row(
    ui: &mut Ui,
    id: &str,
    value: &mut bool,
    title: &str,
    subtitle: &str,
    enabled: bool,
) {
    let id = ui.make_persistent_id(id);
    ui.horizontal(|ui| {
        let _ = toggle_switch(ui, id, value, enabled);
        ui.add_space(2.0);
        remaining_column(ui, |ui| {
            wrapped_label(
                ui,
                title,
                13.0,
                true,
                if enabled {
                    c(238, 238, 238, 235)
                } else {
                    c(238, 238, 238, 110)
                },
            );
            wrapped_label(
                ui,
                subtitle,
                11.4,
                false,
                if enabled {
                    c(184, 192, 204, 160)
                } else {
                    c(184, 192, 204, 80)
                },
            );
        });
    });
}

fn toggle_switch(ui: &mut Ui, id: egui::Id, value: &mut bool, enabled: bool) -> bool {
    let (rect, response) = ui.allocate_exact_size(
        Vec2::new(38.0, 23.0),
        if enabled { Sense::click() } else { Sense::hover() },
    );
    let t = ui
        .ctx()
        .animate_bool_with_time(id.with("toggle"), *value, 0.16);
    if enabled && response.hovered() {
        ui.ctx().set_cursor_icon(egui::CursorIcon::PointingHand);
    }
    let mut clicked = false;
    if enabled && response.clicked() {
        *value = !*value;
        clicked = true;
    }
    let painter = ui.painter();
    let track = mix(c(255, 255, 255, 28), c(240, 245, 255, 255), t);
    let track = if enabled { track } else { track.gamma_multiply(0.45) };
    painter.rect_filled(rect, CornerRadius::same(12), track);
    if enabled && (response.hovered() || response.has_focus()) {
        painter.rect_stroke(
            rect,
            CornerRadius::same(12),
            Stroke::new(1.0, c(255, 255, 255, 110)),
            StrokeKind::Inside,
        );
    }
    let knob_x = rect.left() + 11.5 + 15.0 * t;
    let knob_color = mix(c(255, 255, 255, 170), c(10, 15, 30, 255), t);
    painter.circle_filled(
        Pos2::new(knob_x, rect.center().y),
        8.5,
        if enabled {
            knob_color
        } else {
            knob_color.gamma_multiply(0.45)
        },
    );
    clicked
}

fn progress_card(ui: &mut Ui, app: &InstallerApp) {
    inset_frame().show(ui, |ui| {
        ui.horizontal(|ui| {
            ui.label(
                RichText::new(app.progress_title())
                    .font(font_semi(13.0))
                    .color(TEXT),
            );
            ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                ui.label(
                    RichText::new(format_percent(app.overall_progress))
                        .font(font_regular(12.0))
                        .color(muted()),
                );
            });
        });
        let (track, _) =
            ui.allocate_exact_size(Vec2::new(ui.available_width(), 7.0), Sense::hover());
        ui.painter()
            .rect_filled(track, CornerRadius::same(4), c(255, 255, 255, 24));
        let fraction = app.overall_progress.clamp(0.0, 1.0);
        if fraction > 0.0 {
            let filled = Rect::from_min_size(
                track.min,
                Vec2::new((track.width() * fraction).max(2.0), track.height()),
            );
            ui.painter()
                .rect_filled(filled, CornerRadius::same(4), c(128, 208, 255, 245));
        }
        ui.add_space(5.0);
        let time = ui.ctx().input(|input| input.time);
        for stage in app.stages.clone() {
            if stage.status == StageUiStatus::Skipped {
                continue;
            }
            stage_row(ui, &stage, time);
        }
    });
}

fn stage_icon(ui: &mut Ui, status: StageUiStatus, time: f64) {
    let (rect, _) = ui.allocate_exact_size(Vec2::splat(18.0), Sense::hover());
    let painter = ui.painter();
    let center = rect.center();
    match status {
        StageUiStatus::Pending => {
            painter.circle_stroke(center, 7.0, Stroke::new(1.0, c(255, 255, 255, 40)));
        }
        StageUiStatus::Active => {
            draw_spinner(painter, center, 7.0, time, TEXT);
        }
        StageUiStatus::Done => {
            painter.circle_filled(center, 8.5, c(142, 240, 189, 34));
            painter.circle_stroke(center, 8.5, Stroke::new(1.0, c(142, 240, 189, 105)));
            draw_check(painter, center, 9.0, GREEN);
        }
        StageUiStatus::Warning => {
            painter.circle_filled(center, 8.5, c(255, 213, 138, 32));
            painter.circle_stroke(center, 8.5, Stroke::new(1.0, c(255, 213, 138, 105)));
            painter.text(center, Align2::CENTER_CENTER, "!", font_semi(10.5), AMBER);
        }
        StageUiStatus::Error => {
            painter.circle_filled(center, 8.5, c(255, 159, 166, 34));
            painter.circle_stroke(center, 8.5, Stroke::new(1.0, c(255, 159, 166, 105)));
            let r = 3.2;
            let stroke = Stroke::new(1.6, RED);
            painter.line_segment(
                [
                    Pos2::new(center.x - r, center.y - r),
                    Pos2::new(center.x + r, center.y + r),
                ],
                stroke,
            );
            painter.line_segment(
                [
                    Pos2::new(center.x + r, center.y - r),
                    Pos2::new(center.x - r, center.y + r),
                ],
                stroke,
            );
        }
        StageUiStatus::Skipped => {}
    }
}

fn stage_row(ui: &mut Ui, stage: &StageUi, time: f64) {
    let (color, detail_color) = match stage.status {
        StageUiStatus::Pending => (faint(), faint()),
        StageUiStatus::Active => (TEXT, muted()),
        StageUiStatus::Done => (c(226, 236, 250, 210), faint()),
        StageUiStatus::Warning => (c(255, 228, 186, 235), c(255, 213, 138, 190)),
        StageUiStatus::Error => (c(255, 184, 188, 255), c(255, 159, 166, 210)),
        StageUiStatus::Skipped => return,
    };
    ui.horizontal(|ui| {
        ui.spacing_mut().item_spacing.x = 7.0;
        stage_icon(ui, stage.status, time);
        ui.label(RichText::new(stage.label).font(font_regular(12.5)).color(color));
        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
            if let Some(detail) = &stage.detail {
                ui.add(
                    egui::Label::new(
                        RichText::new(detail)
                            .font(font_regular(11.2))
                            .color(detail_color),
                    )
                    .truncate(),
                );
            }
        });
    });
}

fn result_banner(ui: &mut Ui, app: &InstallerApp) {
    if let Some(failure) = &app.install_error {
        notice_frame(NoticeKind::Error).show(ui, |ui| {
            ui.set_width(ui.available_width());
            ui.label(
                RichText::new("Install failed")
                    .font(font_semi(14.5))
                    .color(notice_text_color(NoticeKind::Error)),
            );
            wrapped_label(
                ui,
                &failure.message,
                12.2,
                false,
                notice_text_color(NoticeKind::Error),
            );
            if let Some(detail) = &failure.output {
                if !detail.trim().is_empty() {
                    ui.label(
                        RichText::new(detail.trim())
                            .font(FontId::new(11.0, FontFamily::Monospace))
                            .color(c(255, 200, 204, 190)),
                    );
                }
            }
            wrapped_label(
                ui,
                "Fix the issue above, then click Install again to try again.",
                12.0,
                false,
                notice_text_color(NoticeKind::Error),
            );
        });
    }
}

fn log_section(ui: &mut Ui, app: &mut InstallerApp) {
    let open = app.show_log;
    let label = if open { "Hide technical log" } else { "Technical log" };
    ui.horizontal(|ui| {
        if ghost_small(ui, label, true) {
            app.show_log = !app.show_log;
        }
        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
            if app.show_log {
                let copied = app
                    .copy_feedback_until
                    .map(|until| Instant::now() < until)
                    .unwrap_or(false);
                if ghost_small(ui, if copied { "Copied" } else { "Copy" }, true) {
                    app.copy_log(ui.ctx());
                }
            }
        });
    });
    if !app.show_log {
        return;
    }
    let log_text = app.log.join("\n");
    egui::Frame::new()
        .fill(c(4, 8, 18, 150))
        .stroke(Stroke::new(1.0, c(255, 255, 255, 22)))
        .corner_radius(12)
        .inner_margin(Margin::symmetric(12, 10))
        .show(ui, |ui| {
            ui.set_width(ui.available_width());
            egui::ScrollArea::vertical()
                .max_height(160.0)
                .stick_to_bottom(true)
                .show(ui, |ui| {
                    ui.add(
                        egui::Label::new(
                            RichText::new(&log_text)
                                .font(FontId::new(10.8, FontFamily::Monospace))
                                .color(c(214, 228, 248, 185)),
                        )
                        .selectable(true)
                        .wrap(),
                    );
                });
        });
}

fn nav_footer(ui: &mut Ui, app: &mut InstallerApp) {
    egui::Panel::bottom("wizard_footer")
        .frame(
            egui::Frame::new()
                .fill(c(7, 11, 22, 205))
                .inner_margin(Margin::symmetric(0, 0)),
        )
        .show(ui, |ui| {
            divider(ui);
            ui.add_space(14.0);
            let available = ui.available_width();
            let outer = ((available - CONTENT_WIDTH) * 0.5).max(SIDE_MARGIN);
            ui.horizontal(|ui| {
                ui.spacing_mut().item_spacing.x = 0.0;
                ui.add_space(outer);
                let width = (available - outer * 2.0).clamp(260.0, CONTENT_WIDTH);
                ui.allocate_ui_with_layout(
                    Vec2::new(width, 42.0),
                    Layout::left_to_right(Align::Center),
                    |ui| {
                        ui.set_width(width);
                        ui.spacing_mut().item_spacing.x = 6.0;
                        let version = format!(
                            "Lunar Installer v{} · {} {}",
                            env!("CARGO_PKG_VERSION"),
                            platform_label(),
                            std::env::consts::ARCH
                        );
                        ui.label(
                            RichText::new(version)
                                .font(font_regular(11.5))
                                .color(faint()),
                        );
                        ui.add_space(4.0);
                        if ghost_small(ui, "Releases ↗", true) {
                            let _ = open_url(LAUNCHER_RELEASES_URL);
                        }
                        if ghost_small(ui, "GitHub ↗", true) {
                            let _ = open_url(LAUNCHER_REPO_URL);
                        }
                        if ghost_small(ui, "Keyboard ↗", true) {
                            let _ = open_url(KEYBOARD_REPO_URL);
                        }

                        ui.with_layout(Layout::right_to_left(Align::Center), |ui| {
                            ui.spacing_mut().item_spacing.x = 10.0;
                match app.step {
                                WizardStep::Prepare => {
                                    if nav_button(ui, "Next →", BtnKind::Primary, true, 132.0) {
                                        app.step = WizardStep::Connect;
                                    }
                                }
                                WizardStep::Connect => {
                                    let can_next = app.can_leave_connect_step();
                                    if nav_button(
                                        ui,
                                        "Next →",
                                        BtnKind::Primary,
                                        can_next,
                                        132.0,
                                    ) {
                                        app.step = WizardStep::Install;
                                    }
                                    let back_enabled = app.phase != Phase::Connecting && !app.is_working();
                                    if nav_button(
                                        ui,
                                        "← Back",
                                        BtnKind::Ghost,
                                        back_enabled,
                                        104.0,
                                    ) && back_enabled
                                    {
                                        app.step = WizardStep::Prepare;
                                    }
                                }
                                WizardStep::Install => {
                                    let installing = app.phase == Phase::Installing;
                                    let can_install = app.install_available() && !installing;
                                    let label = if installing {
                                        "Installing…"
                                    } else if app.phase == Phase::Done {
                                        "Install again"
                                    } else if app
                                        .device
                                        .as_ref()
                                        .map(|device| device.lunar_installed)
                                        .unwrap_or(false)
                                    {
                                        "Update Lunar Launcher"
                                    } else {
                                        "Install Lunar Launcher"
                                    };
                                    if nav_button(
                                        ui,
                                        label,
                                        BtnKind::Primary,
                                        can_install,
                                        164.0,
                                    ) {
                                        app.start_install();
                                    }
                                    if nav_button(
                                        ui,
                                        "← Back",
                                        BtnKind::Ghost,
                                        !installing,
                                        104.0,
                                    ) && !installing
                                    {
                                        app.step = WizardStep::Connect;
                                    }
                                }
                                WizardStep::Done => {
                                    if nav_button(
                                        ui,
                                        "Finish",
                                        BtnKind::Primary,
                                        true,
                                        116.0,
                                    ) {
                                        ui.ctx()
                                            .send_viewport_cmd(egui::ViewportCommand::Close);
                                    }
                                    if nav_button(
                                        ui,
                                        "Install again",
                                        BtnKind::Secondary,
                                        true,
                                        142.0,
                                    ) {
                                        app.install_again();
                                    }
                                }
                            }
                        });
                    },
                );
            });
            ui.add_space(14.0);
        });
}

fn nav_button(
    ui: &mut Ui,
    text: &str,
    kind: BtnKind,
    enabled: bool,
    width: f32,
) -> bool {
    button_sized(ui, text, kind, enabled, Some(width), Some(42.0))
}
