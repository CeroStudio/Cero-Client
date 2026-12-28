//! Places the elements. Computed again when the window or a text changes.

use crate::style::{Align, Length};
use crate::ui::{Rect, Tag, Ui};

impl Ui {
    pub fn layout(&mut self) {
        let (width, height) = self.size;
        self.place(self.root, Rect { x: 0.0, y: 0.0, w: width, h: height });
    }

    /// Height of everything, when the window has this width.
    pub fn content_height(&mut self, width: f32) -> f32 {
        self.outer_height(self.root, width)
    }

    fn visible(&self, node: usize) -> Vec<usize> {
        self.node(node).children.iter().copied().filter(|child| !self.node(*child).hidden).collect()
    }

    /// Width without any constraint.
    fn natural_width(&mut self, node: usize) -> f32 {
        let style = &self.node(node).style;
        if let Some(Length::Pixels(width)) = style.width {
            return width;
        }
        let (padding, gap, cell, max) = (style.padding[1] + style.padding[3], style.gap, style.cell, style.max_width);
        let children = self.visible(node);
        let inner = match self.node(node).tag {
            Tag::Text => self.text_width(node),
            Tag::Icon | Tag::Spinner => 16.0,
            Tag::Row => {
                let sum: f32 = children.iter().map(|child| self.outer_width(*child)).sum();
                sum + gap * children.len().saturating_sub(1) as f32
            }
            Tag::Grid => cell,
            Tag::Image => self.picture_size(node).0,
            Tag::Spacer | Tag::Skin | Tag::Scene | Tag::Object(_) | Tag::Progress | Tag::Slider | Tag::Input => 0.0,
            Tag::Column | Tag::Stack | Tag::Scroll => children.iter().map(|child| self.outer_width(*child)).fold(0.0, f32::max),
        };
        (inner + padding).min(max.unwrap_or(f32::INFINITY))
    }

    fn outer_width(&mut self, node: usize) -> f32 {
        let margin = self.node(node).style.margin;
        self.natural_width(node) + margin[1] + margin[3]
    }

    /// Height when the width is known.
    fn height(&mut self, node: usize, width: f32) -> f32 {
        let style = &self.node(node).style;
        if let Some(Length::Pixels(height)) = style.height {
            return height;
        }
        let (padding, gap) = (style.padding, style.gap);
        let inner = (width - padding[1] - padding[3]).max(0.0);
        let children = self.visible(node);
        let content = match self.node(node).tag {
            Tag::Text => self.text_height(node, inner),
            // These are square.
            Tag::Icon | Tag::Spinner => inner,
            Tag::Input => 34.0,
            Tag::Progress => 4.0,
            Tag::Slider => 16.0,
            Tag::Image => {
                let (w, h) = self.picture_size(node);
                if w > inner { h * inner / w } else { h }
            }
            Tag::Spacer | Tag::Skin | Tag::Scene | Tag::Object(_) => 0.0,
            Tag::Row => {
                let widths = self.row_widths(node, &children, inner);
                children.iter().zip(widths).map(|(child, w)| self.outer_height(*child, w)).fold(0.0, f32::max)
            }
            Tag::Grid => {
                let (columns, cell) = self.columns(node, inner);
                let heights: Vec<f32> = children.iter().map(|child| self.outer_height(*child, cell)).collect();
                let rows: f32 = heights.chunks(columns).map(|row| row.iter().copied().fold(0.0, f32::max)).sum();
                rows + gap * children.len().div_ceil(columns).saturating_sub(1) as f32
            }
            Tag::Column | Tag::Scroll => {
                let mut sum = gap * children.len().saturating_sub(1) as f32;
                for child in children {
                    let width = self.child_width(node, child, inner);
                    sum += self.outer_height(child, width);
                }
                sum
            }
            Tag::Stack => {
                let mut max: f32 = 0.0;
                for child in children {
                    let width = self.layer_width(child, inner);
                    max = max.max(self.outer_height(child, width));
                }
                max
            }
        };
        content + padding[0] + padding[2]
    }

    /// The margins are included in both sizes.
    fn outer_height(&mut self, node: usize, outer_width: f32) -> f32 {
        let margin = self.node(node).style.margin;
        self.height(node, outer_width - margin[1] - margin[3]) + margin[0] + margin[2]
    }

    /// The margins are added to a size in pixels, and included in a percentage.
    fn outer_length(&self, node: usize, length: Length, parent: f32, vertical: bool) -> f32 {
        let [top, right, bottom, left] = self.node(node).style.margin;
        let margins = if vertical { top + bottom } else { left + right };
        match length {
            Length::Pixels(pixels) => pixels + margins,
            Length::Percent(ratio) => ratio * parent,
        }
    }

    /// Outer width of an element of a column.
    fn child_width(&mut self, parent: usize, child: usize, inner: f32) -> f32 {
        let style = &self.node(child).style;
        if let Some(length) = style.width {
            return self.outer_length(child, length, inner, false).min(inner);
        }
        let max = style.max_width.unwrap_or(f32::INFINITY);
        match self.node(parent).style.align.unwrap_or(Align::Stretch) {
            Align::Stretch => inner.min(max),
            _ => self.outer_width(child).min(inner),
        }
    }

    /// Outer width of an element of a stack: all the space, except if it has its own place.
    fn layer_width(&mut self, child: usize, inner: f32) -> f32 {
        let style = &self.node(child).style;
        let max = style.max_width.unwrap_or(f32::INFINITY);
        match (style.width, style.place) {
            (Some(length), _) => self.outer_length(child, length, inner, false).min(inner).min(max),
            (None, None) => inner,
            (None, Some(_)) => self.outer_width(child).min(inner),
        }
    }

    fn row_widths(&mut self, node: usize, children: &[usize], inner: f32) -> Vec<f32> {
        let gaps = self.node(node).style.gap * children.len().saturating_sub(1) as f32;
        let mut free = inner - gaps;
        let mut shares = 0.0;
        let mut widths = Vec::with_capacity(children.len());
        for child in children {
            let style = &self.node(*child).style;
            let (grow, length) = (style.grow, style.width);
            shares += grow;
            let width = match length {
                _ if grow > 0.0 => 0.0,
                Some(length) => self.outer_length(*child, length, inner, false),
                None => self.outer_width(*child),
            };
            free -= width;
            widths.push(width);
        }
        for (child, width) in children.iter().zip(&mut widths) {
            let grow = self.node(*child).style.grow;
            if grow > 0.0 {
                *width = (free.max(0.0)) * grow / shares;
            }
        }
        widths
    }

    fn columns(&self, node: usize, inner: f32) -> (usize, f32) {
        let style = &self.node(node).style;
        let columns = ((inner + style.gap) / (style.cell.max(1.0) + style.gap)).floor().max(1.0);
        (columns as usize, (inner - style.gap * (columns - 1.0)) / columns)
    }

    fn place(&mut self, node: usize, outer: Rect) {
        let margin = self.node(node).style.margin;
        let rect = Rect {
            x: outer.x + margin[3],
            y: outer.y + margin[0],
            w: (outer.w - margin[1] - margin[3]).max(0.0),
            h: (outer.h - margin[0] - margin[2]).max(0.0),
        };
        self.node_mut(node).rect = rect;
        let style = &self.node(node).style;
        let (padding, gap, justify, align) = (style.padding, style.gap, style.justify, style.align);
        let inner = Rect {
            x: rect.x + padding[3],
            y: rect.y + padding[0],
            w: (rect.w - padding[1] - padding[3]).max(0.0),
            h: (rect.h - padding[0] - padding[2]).max(0.0),
        };
        let children = self.visible(node);
        match self.node(node).tag {
            Tag::Row => {
                let widths = self.row_widths(node, &children, inner.w);
                let used: f32 = widths.iter().sum::<f32>() + gap * children.len().saturating_sub(1) as f32;
                let (mut x, extra) = spread(justify, inner.x, inner.w - used, children.len());
                for (child, w) in children.into_iter().zip(widths) {
                    let align = align.unwrap_or(Align::Center);
                    let h = if align == Align::Stretch { inner.h } else { self.fixed_height(child, w, inner.h) };
                    self.place(child, Rect { x, y: inner.y + align.offset(inner.h - h), w, h });
                    x += w + gap + extra;
                }
            }
            Tag::Column => {
                let widths: Vec<f32> = children.iter().map(|child| self.child_width(node, *child, inner.w)).collect();
                let mut free = inner.h - gap * children.len().saturating_sub(1) as f32;
                let mut shares = 0.0;
                let mut heights = Vec::with_capacity(children.len());
                for (child, w) in children.iter().zip(&widths) {
                    let grow = self.node(*child).style.grow;
                    shares += grow;
                    let h = if grow > 0.0 { 0.0 } else { self.fixed_height(*child, *w, inner.h) };
                    free -= h;
                    heights.push(h);
                }
                let left = if shares > 0.0 { 0.0 } else { free };
                let (mut y, extra) = spread(justify, inner.y, left, children.len());
                for ((child, w), mut h) in children.into_iter().zip(widths).zip(heights) {
                    let grow = self.node(child).style.grow;
                    if grow > 0.0 {
                        h = free.max(0.0) * grow / shares;
                    }
                    let x = inner.x + align.unwrap_or_default().offset(inner.w - w);
                    self.place(child, Rect { x, y, w, h });
                    y += h + gap + extra;
                }
            }
            Tag::Scroll => {
                let mut total = gap * children.len().saturating_sub(1) as f32;
                let mut sizes = Vec::with_capacity(children.len());
                for child in &children {
                    let w = self.child_width(node, *child, inner.w);
                    let h = self.outer_height(*child, w);
                    total += h;
                    sizes.push((w, h));
                }
                let hidden = (total - inner.h).max(0.0);
                let moved = if self.node(node).follows_end() { self.follow(node, &children, &sizes, gap, hidden) } else { 0.0 };
                let scroll = &mut self.node_mut(node).scroll;
                scroll.hidden = hidden;
                scroll.target = (scroll.target + moved).clamp(0.0, hidden);
                scroll.shown = (scroll.shown + moved).clamp(0.0, hidden);
                let mut y = inner.y - scroll.shown;
                if self.node(node).follows_end() {
                    self.remember(node, &children, &sizes, gap);
                }
                for (child, (w, h)) in children.into_iter().zip(sizes) {
                    self.place(child, Rect { x: inner.x, y, w, h });
                    y += h + gap;
                }
            }
            Tag::Grid => {
                let (columns, w) = self.columns(node, inner.w);
                let mut y = inner.y;
                for row in children.chunks(columns) {
                    let h = row.iter().map(|child| self.outer_height(*child, w)).fold(0.0, f32::max);
                    for (i, child) in row.iter().enumerate() {
                        self.place(*child, Rect { x: inner.x + i as f32 * (w + gap), y, w, h });
                    }
                    y += h + gap;
                }
            }
            Tag::Stack => {
                for child in children {
                    let w = self.layer_width(child, inner.w);
                    let place = self.node(child).style.place;
                    let fixed = self.node(child).style.height.is_some();
                    let h = if place.is_some() || fixed { self.fixed_height(child, w, inner.h) } else { inner.h };
                    let (horizontal, vertical) = place.unwrap_or_default();
                    let (x, y) = (inner.x + horizontal.offset(inner.w - w), inner.y + vertical.offset(inner.h - h));
                    self.place(child, Rect { x, y, w, h });
                }
            }
            _ => {}
        }
    }

    /// How far to scroll for the player to keep seeing the same thing: the end, or the same elements.
    fn follow(&mut self, node: usize, children: &[usize], sizes: &[(f32, f32)], gap: f32, hidden: f32) -> f32 {
        let scroll = &self.node(node).scroll;
        if scroll.target >= scroll.hidden - 1.0 {
            return hidden - scroll.target.min(scroll.hidden);
        }
        let Some((id, before)) = &scroll.anchor else { return 0.0 };
        let mut y = 0.0;
        for (child, (_, h)) in children.iter().zip(sizes) {
            if self.node(*child).id == *id {
                return y - before;
            }
            y += h + gap;
        }
        0.0
    }

    /// The first element that is seen. The list can be made again: only its name stays.
    fn remember(&mut self, node: usize, children: &[usize], sizes: &[(f32, f32)], gap: f32) {
        let shown = self.node(node).scroll.shown;
        let mut y = 0.0;
        let mut anchor = None;
        for (child, (_, h)) in children.iter().zip(sizes) {
            if y + h > shown && !self.node(*child).id.is_empty() {
                anchor = Some((self.node(*child).id.clone(), y));
                break;
            }
            y += h + gap;
        }
        self.node_mut(node).scroll.anchor = anchor;
    }

    fn fixed_height(&mut self, node: usize, width: f32, parent: f32) -> f32 {
        match self.node(node).style.height {
            Some(length) => self.outer_length(node, length, parent, true).min(parent),
            None => self.outer_height(node, width).min(parent),
        }
    }
}

/// Start, and space added between the elements.
fn spread(justify: Align, start: f32, free: f32, count: usize) -> (f32, f32) {
    let free = free.max(0.0);
    match justify {
        Align::Between if count > 1 => (start, free / (count - 1) as f32),
        _ => (start + justify.offset(free), 0.0),
    }
}
