//! Look of the elements: attributes of the XML files, colors and styles of the theme.

use std::collections::HashMap;

pub type Attrs = Vec<(String, String)>;

#[derive(Clone, Copy, PartialEq, Debug, Default)]
pub struct Color {
    pub r: f32,
    pub g: f32,
    pub b: f32,
    pub a: f32,
}

impl Color {
    pub fn mix(self, other: Color, ratio: f32) -> Color {
        // An invisible color has no tint: only its opacity changes.
        let (from, to) = match (self.a == 0.0, other.a == 0.0) {
            (true, _) => (Color { a: 0.0, ..other }, other),
            (_, true) => (self, Color { a: 0.0, ..self }),
            _ => (self, other),
        };
        let mix = |a: f32, b: f32| a + (b - a) * ratio;
        Color { r: mix(from.r, to.r), g: mix(from.g, to.g), b: mix(from.b, to.b), a: mix(from.a, to.a) }
    }

    pub fn fade(self, opacity: f32) -> Color {
        Color { a: self.a * opacity, ..self }
    }

    /// #RRGGBB or #RRGGBBAA.
    pub fn parse(text: &str) -> Option<Color> {
        let hex = text.strip_prefix('#')?;
        if !matches!(hex.len(), 6 | 8) || !hex.is_ascii() {
            return None;
        }
        let part = |i: usize| hex.get(i..i + 2).and_then(|h| u8::from_str_radix(h, 16).ok()).map(|v| v as f32 / 255.0);
        Some(Color { r: part(0)?, g: part(2)?, b: part(4)?, a: if hex.len() == 8 { part(6)? } else { 1.0 } })
    }
}

#[derive(Default)]
pub struct Theme {
    pub colors: HashMap<String, Color>,
    pub styles: HashMap<String, Attrs>,
}

impl Theme {
    pub fn color(&self, name: &str) -> Option<Color> {
        Color::parse(name).or_else(|| self.colors.get(name).copied())
    }
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Length {
    Pixels(f32),
    Percent(f32),
}

impl Length {
    fn parse(text: &str) -> Option<Length> {
        match text.strip_suffix('%') {
            Some(percent) => percent.parse().ok().map(|p: f32| Length::Percent(p / 100.0)),
            None => text.parse().ok().map(Length::Pixels),
        }
    }
}

#[derive(Clone, Copy, PartialEq, Debug, Default)]
pub enum Align {
    #[default]
    Start,
    Center,
    End,
    Stretch,
    /// Free space between the elements.
    Between,
}

impl Align {
    fn parse(text: &str) -> Option<Align> {
        Some(match text {
            "start" | "left" | "top" => Align::Start,
            "center" => Align::Center,
            "end" | "right" | "bottom" => Align::End,
            "stretch" => Align::Stretch,
            "between" => Align::Between,
            _ => return None,
        })
    }

    /// Where to put something of this size.
    pub fn offset(self, free: f32) -> f32 {
        match self {
            Align::Center => free / 2.0,
            Align::End => free,
            _ => 0.0,
        }
    }
}

/// A color that changes when the mouse is over the element, or when the element is selected.
#[derive(Clone, Copy, Default)]
pub struct StateColor {
    pub normal: Option<Color>,
    pub hover: Option<Color>,
    pub active: Option<Color>,
}

impl StateColor {
    pub fn get(&self, hover: f32, active: bool) -> Option<Color> {
        if active && self.active.is_some() {
            return self.active;
        }
        match (self.normal, self.hover) {
            (normal, Some(over)) if hover > 0.0 => Some(normal.unwrap_or_default().mix(over, hover)),
            (normal, _) => normal,
        }
    }
}

#[derive(Clone, Default)]
pub struct Style {
    pub width: Option<Length>,
    pub height: Option<Length>,
    pub max_width: Option<f32>,
    /// Only for a picture.
    pub max_height: Option<f32>,
    pub grow: f32,
    /// Top, right, bottom, left.
    pub padding: [f32; 4],
    pub margin: [f32; 4],
    pub gap: f32,
    pub align: Option<Align>,
    pub justify: Align,
    /// In a stack: horizontal, then vertical.
    pub place: Option<(Align, Align)>,
    pub background: StateColor,
    pub color: StateColor,
    pub border: StateColor,
    pub line: Option<&'static str>,
    /// Top left, top right, bottom right, bottom left.
    pub radius: [f32; 4],
    pub size: Option<f32>,
    pub bold: bool,
    pub spacing: f32,
    pub upper: bool,
    pub opacity: Option<f32>,
    pub wrap: bool,
    pub text_align: Align,
    pub cell: f32,
    pub pixelated: bool,
    /// The picture fills the element, and what is too long is cut.
    pub cover: bool,
    /// With `cover`: the middle of what stays visible, from 0 to 1, then how much closer it is.
    pub crop: Option<[f32; 3]>,
    /// Only shows this part of the picture: left, top, width and height, for a picture that would have this last width.
    pub part: Option<[f32; 5]>,
    /// Darkens the bottom of the picture, for a text on it.
    pub fade: f32,
    pub stroke: Option<f32>,
    /// A picture drawn in the color of the text.
    pub mask: bool,
    /// A picture that darkens what is under it.
    pub multiply: bool,
    /// Only visible when the mouse is over the parent.
    pub reveal: bool,
}

/// One to four numbers, in the same order as CSS.
fn sides(value: &str) -> Option<[f32; 4]> {
    let numbers: Vec<f32> = value.split_whitespace().map(|n| n.parse().ok()).collect::<Option<_>>()?;
    Some(match numbers[..] {
        [all] => [all; 4],
        [a, b] => [a, b, a, b],
        [a, b, c] => [a, b, c, b],
        [a, b, c, d] => [a, b, c, d],
        _ => return None,
    })
}

impl Style {
    /// The styles of the "class" attribute first, then the attributes of the element.
    pub fn new(theme: &Theme, attrs: &Attrs) -> Result<Style, String> {
        let mut style = Style::default();
        if let Some((_, classes)) = attrs.iter().find(|(name, _)| name == "class") {
            for class in classes.split_whitespace() {
                let shared = theme.styles.get(class).ok_or_else(|| format!("unknown style \"{class}\""))?;
                for (name, value) in shared {
                    style.set(theme, name, value)?;
                }
            }
        }
        for (name, value) in attrs {
            style.set(theme, name, value)?;
        }
        Ok(style)
    }

    fn set(&mut self, theme: &Theme, name: &str, value: &str) -> Result<(), String> {
        self.apply(theme, name, value).ok_or_else(|| format!("invalid {name}: \"{value}\""))
    }

    fn apply(&mut self, theme: &Theme, name: &str, value: &str) -> Option<()> {
        let number = || value.parse::<f32>().ok().filter(|n| n.is_finite());
        match name {
            "width" => self.width = Some(Length::parse(value)?),
            "height" => self.height = Some(Length::parse(value)?),
            "max-width" => self.max_width = Some(number()?),
            "max-height" => self.max_height = Some(number()?),
            "grow" => self.grow = number()?,
            "padding" => self.padding = sides(value)?,
            "margin" => self.margin = sides(value)?,
            "gap" => self.gap = number()?,
            "align" => self.align = Some(Align::parse(value)?),
            "justify" => self.justify = Align::parse(value)?,
            "place" => {
                let (x, y) = value.split_once(' ')?;
                self.place = Some((Align::parse(x)?, Align::parse(y)?));
            }
            "background" => self.background.normal = Some(theme.color(value)?),
            "hover-background" => self.background.hover = Some(theme.color(value)?),
            "active-background" => self.background.active = Some(theme.color(value)?),
            "color" => self.color.normal = Some(theme.color(value)?),
            "hover-color" => self.color.hover = Some(theme.color(value)?),
            "active-color" => self.color.active = Some(theme.color(value)?),
            "border" => self.border.normal = Some(theme.color(value)?),
            "hover-border" => self.border.hover = Some(theme.color(value)?),
            "active-border" => self.border.active = Some(theme.color(value)?),
            "line" => self.line = Some(["top", "right", "bottom", "left"].into_iter().find(|side| *side == value)?),
            "radius" => self.radius = sides(value)?,
            "size" => self.size = Some(number()?),
            "weight" => self.bold = value == "bold",
            "spacing" => self.spacing = number()?,
            "upper" => self.upper = value == "true",
            "opacity" => self.opacity = Some(number()?),
            "wrap" => self.wrap = value == "true",
            "text-align" => self.text_align = Align::parse(value)?,
            "cell" => self.cell = number()?,
            "pixelated" => self.pixelated = value == "true",
            "fit" => self.cover = value == "cover",
            "crop" => {
                let parts: Vec<f32> = value.split(' ').map(|part| part.parse().ok().filter(|n: &f32| n.is_finite())).collect::<Option<_>>()?;
                self.crop = Some(parts.try_into().ok().filter(|[_, _, closer]: &[f32; 3]| (1.0..=8.0).contains(closer))?);
            }
            "part" => {
                let parts: Vec<f32> = value.split(' ').map(|part| part.parse().ok().filter(|n: &f32| *n >= 0.0 && n.is_finite())).collect::<Option<_>>()?;
                self.part = Some(parts.try_into().ok().filter(|[x, _, w, h, all]: &[f32; 5]| *w > 0.0 && *h > 0.0 && x + w <= *all)?);
            }
            "fade" => self.fade = number()?.clamp(0.0, 1.0),
            "mask" => self.mask = value == "true",
            "blend" => self.multiply = value == "multiply",
            "reveal" => self.reveal = value == "true",
            "stroke" => self.stroke = Some(number()?),
            _ => {} // read by the element itself
        }
        Some(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn colors() {
        assert_eq!(Color::parse("#ff000080").unwrap().r, 1.0);
        assert!(Color::parse("#ff00").is_none());
        assert!(Color::parse("#é00000").is_none());
        let clear = Color::default().mix(Color::parse("#ffffff").unwrap(), 0.5);
        assert_eq!((clear.r, clear.a), (1.0, 0.5));
    }

    #[test]
    fn classes_then_attributes() {
        let mut theme = Theme::default();
        theme.styles.insert("big".into(), vec![("size".into(), "20".into()), ("gap".into(), "3".into())]);
        let attrs = vec![("size".to_string(), "9".to_string()), ("class".to_string(), "big".to_string())];
        let style = Style::new(&theme, &attrs).unwrap();
        assert_eq!((style.size, style.gap), (Some(9.0), 3.0));
        assert!(Style::new(&theme, &vec![("gap".into(), "x".into())]).is_err());
    }
}
