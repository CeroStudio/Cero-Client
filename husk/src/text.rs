//! Measures and draws text.

use crate::style::{Align, Color};
use cosmic_text::{fontdb, Attrs, Buffer, Family, FontSystem, LayoutGlyph, Metrics, Shaping, SwashCache, SwashContent, Weight, Wrap};
use std::collections::HashMap;
use std::rc::Rc;
use tiny_skia::{Pixmap, PremultipliedColorU8};

const LINE_HEIGHT: f32 = 1.4;
/// More than the texts of a very long list, which is measured again for each frame while it scrolls.
const MAX_CACHED: usize = 6000;
const NORMAL: Weight = Weight(600);
const BOLD: Weight = Weight(800);

#[derive(Clone, Copy, PartialEq)]
pub struct Font {
    /// In real pixels.
    pub size: f32,
    pub bold: bool,
    /// Between the letters, in parts of the size.
    pub spacing: f32,
}

pub struct Line {
    glyphs: Vec<LayoutGlyph>,
    baseline: f32,
    width: f32,
}

pub struct Shaped {
    pub width: f32,
    pub height: f32,
    lines: Vec<Line>,
}

impl Shaped {
    /// Place in the text of the first line that is the nearest to x.
    pub fn index_at(&self, x: f32) -> usize {
        let Some(line) = self.lines.first() else { return 0 };
        let after = line.glyphs.iter().find(|glyph| x < glyph.x + glyph.w / 2.0);
        after.map(|glyph| glyph.start).or(line.glyphs.last().map(|glyph| glyph.end)).unwrap_or(0)
    }
}

/// Fonts of Linux, Windows and macOS, for the letters that ours does not have.
const CHINESE: &[&str] = &["Noto Sans CJK SC", "Noto Sans SC", "Source Han Sans SC", "Microsoft YaHei UI", "PingFang SC", "WenQuanYi Micro Hei"];
const JAPANESE: &[&str] = &["Noto Sans CJK JP", "Noto Sans JP", "Source Han Sans JP", "Yu Gothic UI", "Yu Gothic", "Hiragino Sans"];
const KOREAN: &[&str] = &["Noto Sans CJK KR", "Noto Sans KR", "Source Han Sans KR", "Malgun Gothic", "Apple SD Gothic Neo"];
const OTHERS: &[&str] = &["Noto Sans", "Segoe UI", "Helvetica Neue", "DejaVu Sans", "Liberation Sans"];

type Key = (String, u32, bool, u32, Option<u32>);

pub struct Texts {
    fonts: FontSystem,
    family: String,
    glyphs: SwashCache,
    shaped: HashMap<Key, Rc<Shaped>>,
    known: HashMap<char, bool>,
    system_loaded: bool,
    japanese: bool,
}

impl Texts {
    pub fn new() -> Texts {
        Texts {
            fonts: FontSystem::new_with_locale_and_db("en-US".into(), fontdb::Database::new()),
            family: String::new(),
            glyphs: SwashCache::new(),
            shaped: HashMap::new(),
            known: HashMap::new(),
            system_loaded: false,
            japanese: false,
        }
    }

    pub fn add_font(&mut self, data: Vec<u8>) -> Result<(), String> {
        self.fonts.db_mut().load_font_data(data);
        let face = self.fonts.db().faces().last().ok_or("unreadable font")?;
        if self.family.is_empty() {
            self.family = face.families.first().map(|(name, _)| name.clone()).unwrap_or_default();
        }
        Ok(())
    }

    /// Chinese and Japanese share letters that they do not draw in the same way.
    pub fn set_language(&mut self, code: &str) {
        self.japanese = code.starts_with("ja");
        self.shaped.clear();
    }

    /// Does our font have this letter?
    fn knows(&mut self, c: char) -> bool {
        if let Some(known) = self.known.get(&c) {
            return *known;
        }
        let id = self.fonts.db().faces().next().map(|face| face.id);
        let font = id.and_then(|id| self.fonts.get_font(id, NORMAL));
        let known = c.is_control() || font.is_some_and(|font| font.as_swash().charmap().map(c) != 0);
        self.known.insert(c, known);
        known
    }

    /// The parts of a text that need another font than ours, with the families that can draw them.
    fn parts<'a>(&mut self, text: &'a str) -> Vec<(&'a str, Option<&'static [&'static str]>)> {
        let japanese = self.japanese || text.chars().any(|c| matches!(c, '\u{3041}'..='\u{30FF}'));
        let mut parts: Vec<(usize, Option<&'static [&'static str]>)> = vec![];
        for (at, c) in text.char_indices() {
            let families = if self.knows(c) {
                None
            } else {
                Some(match c {
                    '\u{1100}'..='\u{11FF}' | '\u{3130}'..='\u{318F}' | '\u{AC00}'..='\u{D7FF}' => KOREAN,
                    '\u{2E80}'..='\u{9FFF}' | '\u{F900}'..='\u{FAFF}' | '\u{FF00}'..='\u{FFEF}' if japanese => JAPANESE,
                    '\u{2E80}'..='\u{9FFF}' | '\u{F900}'..='\u{FAFF}' | '\u{FF00}'..='\u{FFEF}' => CHINESE,
                    _ => OTHERS,
                })
            };
            if parts.last().is_none_or(|(_, last)| *last != families) {
                parts.push((at, families));
            }
        }
        let ends = parts.iter().skip(1).map(|(at, _)| *at).chain([text.len()]).collect::<Vec<_>>();
        parts.into_iter().zip(ends).map(|((start, families), end)| (&text[start..end], families)).collect()
    }

    /// The first of these families that is installed, in its nearest weight: a family without the exact one would
    /// be replaced by any other font.
    fn installed(&self, families: &[&'static str], wanted: Weight) -> Option<(&'static str, Weight)> {
        families.iter().find_map(|family| {
            let faces = self.fonts.db().faces().filter(|face| face.families.iter().any(|(name, _)| name == family));
            let weight = faces.map(|face| face.weight).min_by_key(|weight| (weight.0.abs_diff(wanted.0), weight.0))?;
            Some((*family, weight))
        })
    }

    /// On several lines if a width is given.
    pub fn shape(&mut self, text: &str, font: Font, width: Option<f32>) -> Rc<Shaped> {
        let key = (text.to_string(), font.size.to_bits(), font.bold, font.spacing.to_bits(), width.map(f32::to_bits));
        if let Some(shaped) = self.shaped.get(&key) {
            return shaped.clone();
        }
        let parts = self.parts(text);
        // The fonts of the system take memory: they are only read for a letter that ours does not have.
        if !self.system_loaded && parts.iter().any(|(_, families)| families.is_some()) {
            self.fonts.db_mut().load_system_fonts();
            self.system_loaded = true;
            self.shaped.clear();
        }
        let line_height = (font.size * LINE_HEIGHT).round().max(1.0);
        // The library of the text stops everything when there is no font at all.
        if text.is_empty() || self.fonts.db().is_empty() {
            return Rc::new(Shaped { width: 0.0, height: line_height, lines: vec![] });
        }
        let weight = if font.bold { BOLD } else { NORMAL };
        let others: Vec<_> = parts.iter().map(|(_, families)| self.installed((*families)?, weight)).collect();
        let mut buffer = Buffer::new(&mut self.fonts, Metrics::new(font.size.max(1.0), line_height));
        buffer.set_wrap(if width.is_some() { Wrap::WordOrGlyph } else { Wrap::None });
        buffer.set_size(width, None);
        let mut attrs = Attrs::new().family(Family::Name(&self.family)).weight(weight);
        if font.spacing != 0.0 {
            attrs = attrs.letter_spacing(font.spacing);
        }
        let spans = parts.iter().zip(&others).map(|((part, _), other)| match other {
            Some((family, weight)) => (*part, attrs.clone().family(Family::Name(family)).weight(*weight)),
            None => (*part, attrs.clone()),
        });
        buffer.set_rich_text(spans, &attrs, Shaping::Advanced, None);
        buffer.shape_until_scroll(&mut self.fonts, false);
        let lines: Vec<Line> = buffer
            .layout_runs()
            .map(|run| Line { glyphs: run.glyphs.to_vec(), baseline: run.line_y, width: run.line_w })
            .collect();
        let shaped = Rc::new(Shaped {
            width: lines.iter().fold(0.0, |max, line| line.width.max(max)),
            height: lines.len().max(1) as f32 * line_height,
            lines,
        });
        if self.shaped.len() > MAX_CACHED {
            self.shaped.clear();
        }
        self.shaped.insert(key, shaped.clone());
        shaped
    }

    /// Cut with "…" if it is wider than the width.
    pub fn fit(&mut self, text: &str, font: Font, width: f32) -> Rc<Shaped> {
        let whole = self.shape(text, font, None);
        // Half a pixel, for the rounding of the layout.
        if whole.width <= width + 0.5 {
            return whole;
        }
        let ends: Vec<usize> = text.char_indices().map(|(i, _)| i).collect();
        let (mut low, mut high) = (0, ends.len());
        while low + 1 < high {
            let middle = (low + high) / 2;
            let cut = format!("{}…", text[..ends[middle]].trim_end());
            if self.shape(&cut, font, None).width <= width { low = middle } else { high = middle }
        }
        self.shape(&format!("{}…", text[..ends[low]].trim_end()), font, None)
    }

    pub fn draw(&mut self, target: &mut Pixmap, shaped: &Shaped, x: f32, y: f32, width: f32, align: Align, color: Color) {
        for line in &shaped.lines {
            let left = x + align.offset(width - line.width);
            for glyph in &line.glyphs {
                let physical = glyph.physical((left, y + line.baseline), 1.0);
                let Some(image) = self.glyphs.get_image(&mut self.fonts, physical.cache_key) else { continue };
                let place = image.placement;
                let (left, top) = (physical.x + place.left, physical.y - place.top);
                let colored = image.content == SwashContent::Color;
                blend(target, &image.data, colored, left, top, place.width as i32, place.height as i32, color);
            }
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn blend(target: &mut Pixmap, data: &[u8], colored: bool, left: i32, top: i32, width: i32, height: i32, color: Color) {
    let (target_width, target_height) = (target.width() as i32, target.height() as i32);
    let pixels = target.pixels_mut();
    let ink = [color.r * 255.0, color.g * 255.0, color.b * 255.0];
    for y in top.max(0)..(top + height).min(target_height) {
        for x in left.max(0)..(left + width).min(target_width) {
            let index = ((y - top) * width + x - left) as usize;
            // Emojis have their own colors.
            let (source, cover) = if colored {
                let Some(&[r, g, b, a]) = data.get(index * 4..index * 4 + 4) else { continue };
                ([r as f32, g as f32, b as f32], a as f32 / 255.0 * color.a)
            } else {
                let Some(cover) = data.get(index) else { continue };
                (ink, *cover as f32 / 255.0 * color.a)
            };
            if cover <= 0.0 {
                continue;
            }
            let pixel = &mut pixels[(y * target_width + x) as usize];
            let mix = |under: u8, over: f32| (under as f32 * (1.0 - cover) + over * cover).round() as u8;
            let alpha = mix(pixel.alpha(), 255.0);
            let [r, g, b] = [mix(pixel.red(), source[0]), mix(pixel.green(), source[1]), mix(pixel.blue(), source[2])];
            if let Some(mixed) = PremultipliedColorU8::from_rgba(r.min(alpha), g.min(alpha), b.min(alpha), alpha) {
                *pixel = mixed;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn each_script_has_its_fonts() {
        let mut texts = Texts::new();
        texts.add_font(std::fs::read("../assets/ui/fonts/PlusJakartaSans-SemiBold.ttf").unwrap()).unwrap();
        assert_eq!(texts.parts("Čeština, Tiếng Việt"), [("Čeština, Tiếng Việt", None)]);
        assert_eq!(texts.parts("Java 설치"), [("Java ", None), ("설치", Some(KOREAN))]);
        assert_eq!(texts.parts("设置"), [("设置", Some(CHINESE))]);
        assert_eq!(texts.parts("設定する"), [("設定する", Some(JAPANESE))]);
        texts.set_language("ja-jp");
        assert_eq!(texts.parts("設定"), [("設定", Some(JAPANESE))]);
        assert!(texts.parts("").is_empty());
    }
}
