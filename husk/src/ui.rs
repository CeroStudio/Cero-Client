//! The elements on the screen, and what the player does with them.

use crate::image::{resize, Icon};
use crate::lang::Languages;
use crate::paint::{copy, ink, Area, Painter};
use crate::model::Piece;
use crate::scene::{Object, Part, Scene, Shape, Stage, Texture};
use crate::skin::{self, Limb, Skin};
use crate::style::{Align, Attrs, Color, Style, Theme};
use crate::text::{Font, Shaped, Texts};
use glam::Mat4;
use std::borrow::Cow;
use std::collections::HashMap;
use std::ops::Range;
use std::rc::Rc;
use tiny_skia::{Pixmap, PremultipliedColorU8};

const DEFAULT_SIZE: f32 = 13.0;
const HOVER_SECONDS: f32 = 0.12;
const SCROLL_STEP: f32 = 60.0;
/// Size of the round part of a slider.
const KNOB: f32 = 14.0;
const SCROLL_SECONDS: f32 = 0.08;
const SKIN_SECONDS: f32 = 1.0 / 30.0;
const CARET_SECONDS: f32 = 0.5;
/// Before the text about the element under the mouse.
const TIP_SECONDS: f32 = 0.25;
const TIP_SIZE: f32 = 11.0;
const MAX_DEPTH: usize = 64;

#[derive(Clone, Copy, PartialEq, Default, Debug)]
pub struct Rect {
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
}

impl Rect {
    fn contains(&self, (x, y): (f32, f32)) -> bool {
        x >= self.x && y >= self.y && x < self.x + self.w && y < self.y + self.h
    }
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Tag {
    Row,
    Column,
    Stack,
    Scroll,
    Grid,
    Spacer,
    Text,
    Icon,
    Image,
    Input,
    Progress,
    Slider,
    Skin,
    Spinner,
    /// Only contains objects, which are not in the layout.
    Scene,
    Object(Shape),
}

impl Tag {
    /// A button is a row that can be clicked.
    fn parse(name: &str) -> Option<Tag> {
        Some(match name {
            "row" | "button" => Tag::Row,
            "column" => Tag::Column,
            "stack" => Tag::Stack,
            "scroll" => Tag::Scroll,
            "grid" => Tag::Grid,
            "spacer" => Tag::Spacer,
            "text" => Tag::Text,
            "icon" => Tag::Icon,
            "image" => Tag::Image,
            "input" => Tag::Input,
            "progress" => Tag::Progress,
            "slider" => Tag::Slider,
            "skin" => Tag::Skin,
            "spinner" => Tag::Spinner,
            "scene" => Tag::Scene,
            "group" => Tag::Object(Shape::Group),
            "model" => Tag::Object(Shape::Model),
            "box" => Tag::Object(Shape::Box),
            "plane" => Tag::Object(Shape::Plane),
            "sphere" => Tag::Object(Shape::Sphere),
            "character" => Tag::Object(Shape::Character),
            _ => return None,
        })
    }
}

/// An element of a layout file, before it is on the screen.
#[derive(Clone)]
struct Blueprint {
    tag: Tag,
    attrs: Attrs,
    children: Vec<Blueprint>,
}

#[derive(Default)]
pub struct Scroll {
    pub shown: f32,
    pub target: f32,
    pub hidden: f32,
    /// With follow="end": first element that is seen, and its place.
    pub anchor: Option<(String, f32)>,
}

struct View {
    yaw: f32,
    pitch: f32,
    time: f32,
}

pub struct Node {
    pub tag: Tag,
    pub id: String,
    pub style: Style,
    pub children: Vec<usize>,
    pub hidden: bool,
    pub rect: Rect,
    pub scroll: Scroll,
    attrs: Attrs,
    parent: usize,
    clickable: bool,
    disabled: bool,
    active: bool,
    hovered: bool,
    hover: f32,
    /// Text already translated, value of a field, or name of a picture.
    text: String,
    caret: usize,
    /// Other end of what is selected.
    mark: usize,
    /// Part of a long text that is hidden on the left, in real pixels.
    shift: f32,
    /// Has elements that are only visible with the mouse.
    reveals: bool,
    progress: (f32, f32), // shown, target
    view: View,
    scene: Option<Box<Scene>>,
    object: Option<Box<Object>>,
}

impl Node {
    fn attr(&self, name: &str) -> Option<&str> {
        self.attrs.iter().find(|(key, _)| key == name).map(|(_, value)| value.as_str())
    }

    fn is(&self, name: &str) -> bool {
        self.attr(name) == Some("true")
    }

    /// Something that always moves. A still character neither walks nor turns with the mouse.
    fn moves(&self) -> bool {
        self.tag == Tag::Spinner || self.tag == Tag::Skin && self.turns() && !self.text.is_empty()
    }

    pub fn follows_end(&self) -> bool {
        self.attr("follow") == Some("end")
    }

    fn selected(&self) -> Range<usize> {
        self.caret.min(self.mark)..self.caret.max(self.mark)
    }

    /// Replaces what is selected.
    fn write(&mut self, text: &str) {
        let selected = self.selected();
        self.caret = selected.start + text.len();
        self.mark = self.caret;
        self.text.replace_range(selected, text);
    }

    fn number(&self, name: &str, default: f32) -> f32 {
        self.attr(name).and_then(|value| value.parse().ok()).unwrap_or(default)
    }

    /// Smallest and biggest values of a slider.
    fn limits(&self) -> (f32, f32) {
        (self.number("min", 0.0), self.number("max", 1.0))
    }

    fn turns(&self) -> bool {
        self.tag == Tag::Skin && !self.is("still") || self.tag == Tag::Scene && self.is("turn")
    }
}

struct Picture {
    pixels: Rc<Pixmap>,
    /// Already drawn at a size.
    resized: HashMap<(u32, u32), Rc<Pixmap>>,
    characters: HashMap<(u32, u32), Rc<Pixmap>>, // without a cape
    skin: Option<Skin>,
    /// Only when a scene uses it.
    texture: Option<Rc<Texture>>,
    character: Option<Rc<(Rc<Texture>, Vec<Limb>)>>,
}

pub struct Event {
    pub kind: &'static str,
    pub id: String,
    pub value: String,
}

#[derive(Clone, Copy, PartialEq)]
pub enum Key {
    Enter,
    Escape,
    Backspace,
    Delete,
    Left,
    Right,
    Home,
    End,
}

/// What comes from the parents.
#[derive(Clone, Copy)]
struct Look {
    color: Color,
    opacity: f32,
    hover: f32,
    active: bool,
}

/// Reads a file of the application.
pub type Reader<'a> = &'a dyn Fn(&str) -> Option<Vec<u8>>;

pub struct Ui {
    nodes: Vec<Option<Node>>,
    pub root: usize,
    /// In units of the interface.
    pub size: (f32, f32),
    /// The radius of the first element is the one of the window.
    pub cut_corners: bool,
    pub languages: Languages,
    pub events: Vec<Event>,
    ids: HashMap<String, usize>,
    templates: HashMap<String, Blueprint>,
    theme: Theme,
    texts: Texts,
    icons: HashMap<String, Icon>,
    pictures: HashMap<String, Picture>,
    models: HashMap<String, Rc<Vec<Piece>>>,
    pub stage: Stage,
    scale: f32,
    frame: Option<Pixmap>,
    /// Memory of the last painter.
    memory: Vec<u8>,
    damage: Option<Area>,
    moved: bool, // the elements must be placed again
    mouse: Option<(f32, f32)>,
    pressed: Option<usize>,
    turning: Option<(usize, f32, f32)>,
    /// Field where the mouse selects.
    selecting: Option<usize>,
    sliding: Option<usize>,
    focus: Option<usize>,
    caret_time: f32,
    skin_time: f32,
    /// Element under the mouse that explains itself, and for how long.
    tip: Option<(usize, f32)>,
    tip_area: Option<Area>,
}

fn text(bytes: Option<Vec<u8>>, path: &str) -> Result<String, String> {
    String::from_utf8(bytes.ok_or_else(|| format!("{path}: missing file"))?).map_err(|_| format!("{path}: invalid UTF-8"))
}

/// The picture, ready for a scene.
fn texture(pictures: &mut HashMap<String, Picture>, name: &str) -> Option<Rc<Texture>> {
    let picture = pictures.get_mut(name)?;
    let pixels = &picture.pixels;
    Some(picture.texture.get_or_insert_with(|| Rc::new(Texture::new(pixels.clone()))).clone())
}

/// A character does not fill a wide area.
fn character_width(height: u32) -> u32 {
    (height as f32 * skin::VISIBLE.0 / skin::VISIBLE.1).ceil() as u32
}

fn attributes(node: roxmltree::Node) -> Attrs {
    node.attributes().map(|a| (a.name().to_string(), a.value().to_string())).collect()
}

impl Ui {
    pub fn new() -> Ui {
        let mut ui = Ui {
            nodes: vec![],
            root: 0,
            size: (0.0, 0.0),
            cut_corners: true,
            languages: Languages::default(),
            events: vec![],
            ids: HashMap::new(),
            templates: HashMap::new(),
            theme: Theme::default(),
            texts: Texts::new(),
            icons: HashMap::new(),
            pictures: HashMap::new(),
            models: HashMap::new(),
            stage: Stage::new(),
            scale: 1.0,
            frame: None,
            memory: vec![],
            damage: None,
            moved: true,
            mouse: None,
            pressed: None,
            turning: None,
            selecting: None,
            sliding: None,
            focus: None,
            caret_time: 0.0,
            skin_time: 0.0,
            tip: None,
            tip_area: None,
        };
        let root = Blueprint { tag: Tag::Stack, attrs: vec![], children: vec![] };
        ui.root = ui.insert(&root, 0, "").expect("no attribute");
        ui
    }

    pub fn node(&self, node: usize) -> &Node {
        self.nodes[node].as_ref().expect("removed element")
    }

    pub fn node_mut(&mut self, node: usize) -> &mut Node {
        self.nodes[node].as_mut().expect("removed element")
    }

    fn find(&self, id: &str) -> Result<usize, String> {
        self.ids.get(id).copied().ok_or_else(|| format!("element \"{id}\" not found"))
    }

    // --- Files ---

    /// Colors, styles and fonts.
    pub fn load_theme(&mut self, path: &str, read: Reader) -> Result<(), String> {
        let xml = text(read(path), path)?;
        let document = roxmltree::Document::parse(&xml).map_err(|e| format!("{path} : {e}"))?;
        let mut theme = Theme::default();
        for node in document.root_element().children().filter(|n| n.is_element()) {
            let name = node.attribute("name").unwrap_or("");
            match node.tag_name().name() {
                "color" => {
                    let value = node.attribute("value").unwrap_or("");
                    let color = Color::parse(value).ok_or_else(|| format!("{path}: invalid color {name} \"{value}\""))?;
                    theme.colors.insert(name.into(), color);
                }
                "style" => {
                    let mut attrs = attributes(node);
                    attrs.retain(|(key, _)| key != "name");
                    theme.styles.insert(name.into(), attrs);
                }
                "font" => {
                    let file = node.attribute("file").unwrap_or("");
                    self.texts.add_font(read(file).ok_or_else(|| format!("{file}: missing file"))?)?;
                }
                other => return Err(format!("{path}: unknown element <{other}>")),
            }
        }
        self.theme = theme;
        for node in (0..self.nodes.len()).filter(|i| self.nodes[*i].is_some()).collect::<Vec<_>>() {
            self.node_mut(node).style = Style::new(&self.theme, &self.node(node).attrs)?;
        }
        self.redraw_scenes();
        self.moved = true;
        Ok(())
    }

    pub fn set_color(&mut self, name: &str, value: &str) -> Result<(), String> {
        let color = Color::parse(value).ok_or_else(|| format!("invalid color \"{value}\""))?;
        self.theme.colors.insert(name.into(), color);
        for node in (0..self.nodes.len()).filter(|i| self.nodes[*i].is_some()).collect::<Vec<_>>() {
            self.node_mut(node).style = Style::new(&self.theme, &self.node(node).attrs)?;
        }
        self.redraw_scenes();
        self.moved = true;
        Ok(())
    }

    /// Adds a layout file over what is already shown.
    pub fn load(&mut self, path: &str, read: Reader) -> Result<(), String> {
        if let Some(screen) = self.read_layout(path, read, 0)? {
            self.insert(&screen, self.root, "").map_err(|e| format!("{path} : {e}"))?;
        }
        Ok(())
    }

    fn read_layout(&mut self, path: &str, read: Reader, depth: usize) -> Result<Option<Blueprint>, String> {
        let xml = text(read(path), path)?;
        // The DTD are refused by default: a file cannot read another one with them.
        let document = roxmltree::Document::parse(&xml).map_err(|e| format!("{path} : {e}"))?;
        self.blueprint(document.root_element(), read, depth).map_err(|e| format!("{path} : {e}"))
    }

    fn blueprint(&mut self, node: roxmltree::Node, read: Reader, depth: usize) -> Result<Option<Blueprint>, String> {
        if depth > MAX_DEPTH {
            return Err("too many nested elements".into());
        }
        let name = node.tag_name().name();
        if name == "include" {
            return self.read_layout(node.attribute("src").unwrap_or(""), read, depth + 1);
        }
        let mut children = vec![];
        for child in node.children().filter(|n| n.is_element()) {
            children.extend(self.blueprint(child, read, depth + 1)?);
        }
        if name == "template" {
            let content = children.pop().ok_or("empty <template>")?;
            self.templates.insert(node.attribute("id").unwrap_or("").into(), content);
            return Ok(None);
        }
        let tag = Tag::parse(name).ok_or_else(|| format!("unknown element <{name}>"))?;
        let mut attrs = attributes(node);
        if name == "button" && !attrs.iter().any(|(key, _)| key == "click") {
            attrs.push(("click".into(), "true".into()));
        }
        if let (Tag::Icon, Some(icon)) = (tag, node.attribute("name")) {
            self.load_icon(icon, read)?;
        }
        if let (Tag::Object(Shape::Model), Some(file)) = (tag, node.attribute("src")) {
            self.load_model(file, read)?;
        }
        Ok(Some(Blueprint { tag, attrs, children }))
    }

    /// Without extension, it is the name of a model given by the application.
    pub fn load_model(&mut self, name: &str, read: Reader) -> Result<(), String> {
        if !self.models.contains_key(name) && (name.ends_with(".glb") || name.ends_with(".json")) {
            let pieces = read(name).ok_or("missing file".to_string()).and_then(|data| crate::model::read(&data));
            self.models.insert(name.into(), Rc::new(pieces.map_err(|e| format!("{name}: {e}"))?));
        }
        Ok(())
    }

    /// Without pieces, the model is forgotten.
    pub fn set_model(&mut self, name: &str, pieces: Option<Vec<Piece>>) {
        self.models.remove(name);
        self.models.extend(pieces.map(|pieces| (name.to_string(), Rc::new(pieces))));
        self.redraw_scenes();
    }

    pub fn is_model(&self, id: &str) -> bool {
        self.find(id).is_ok_and(|node| self.node(node).tag == Tag::Object(Shape::Model))
    }

    pub fn load_icon(&mut self, name: &str, read: Reader) -> Result<(), String> {
        if !self.icons.contains_key(name) {
            let path = format!("ui/icons/{name}.svg");
            let icon = Icon::parse(&text(read(&path), &path)?).map_err(|e| format!("{path} : {e}"))?;
            self.icons.insert(name.into(), icon);
        }
        Ok(())
    }

    /// The elements of a template are named "key/id", and its first one "key".
    fn insert(&mut self, blueprint: &Blueprint, parent: usize, key: &str) -> Result<usize, String> {
        let style = Style::new(&self.theme, &blueprint.attrs)?;
        let is_object = |tag| matches!(tag, Tag::Object(_));
        if let Some(parent) = self.nodes.get(parent).and_then(Option::as_ref) {
            if is_object(blueprint.tag) != (is_object(parent.tag) || parent.tag == Tag::Scene) {
                return Err("a <scene> contains the 3D objects, and nothing else".into());
            }
        }
        let mut node = Node {
            tag: blueprint.tag,
            id: String::new(),
            style,
            children: vec![],
            hidden: false,
            rect: Rect::default(),
            scroll: Scroll::default(),
            attrs: blueprint.attrs.clone(),
            parent,
            clickable: false,
            disabled: false,
            active: false,
            hovered: false,
            hover: 0.0,
            text: String::new(),
            caret: 0,
            mark: 0,
            shift: 0.0,
            reveals: false,
            progress: (0.0, 0.0),
            view: View { yaw: 0.45, pitch: 0.12, time: 0.0 },
            scene: if blueprint.tag == Tag::Scene { Some(Box::new(Scene::new(&blueprint.attrs)?)) } else { None },
            object: if is_object(blueprint.tag) { Some(Box::new(Object::new(&blueprint.attrs)?)) } else { None },
        };
        node.hidden = node.is("hidden");
        node.disabled = node.is("disabled");
        node.active = node.is("active");
        node.clickable = node.is("click");
        node.text = match blueprint.tag {
            Tag::Text => node.attr("text").unwrap_or("").into(),
            Tag::Image | Tag::Skin => node.attr("src").unwrap_or("").into(),
            Tag::Slider => node.attr("value").or(node.attr("min")).unwrap_or("0").into(),
            _ => String::new(),
        };
        let id = node.attr("id").unwrap_or("").to_string();
        if node.style.reveal {
            self.node_mut(parent).reveals = true;
        }
        node.id = if key.is_empty() || id.is_empty() { id } else { format!("{key}/{id}") };
        let index = self.nodes.iter().position(Option::is_none).unwrap_or(self.nodes.len());
        if index == self.nodes.len() {
            self.nodes.push(None);
        }
        if !node.id.is_empty() && self.ids.insert(node.id.clone(), index).is_some() {
            return Err(format!("duplicate element \"{}\"", node.id));
        }
        self.nodes[index] = Some(node);
        for child in &blueprint.children {
            self.insert(child, index, key)?;
        }
        if index != parent {
            self.node_mut(parent).children.push(index);
        }
        if is_object(blueprint.tag) {
            self.redraw_scenes();
        }
        self.moved = true;
        Ok(index)
    }

    // --- Changes made by the application ---

    pub fn add(&mut self, parent: &str, template: &str, key: &str) -> Result<(), String> {
        let parent = self.find(parent)?;
        if self.ids.contains_key(key) {
            return Err(format!("duplicate element \"{key}\""));
        }
        let mut blueprint = self.templates.get(template).cloned().ok_or_else(|| format!("template \"{template}\" not found"))?;
        blueprint.attrs.retain(|(name, _)| name != "id");
        let index = self.insert(&blueprint, parent, key)?;
        self.node_mut(index).id = key.into();
        self.ids.insert(key.into(), index);
        Ok(())
    }

    pub fn remove(&mut self, id: &str) -> Result<(), String> {
        let node = self.find(id)?;
        let parent = self.node(node).parent;
        self.node_mut(parent).children.retain(|child| *child != node);
        self.delete(node);
        Ok(())
    }

    pub fn clear(&mut self, id: &str) -> Result<(), String> {
        let node = self.find(id)?;
        for child in std::mem::take(&mut self.node_mut(node).children) {
            self.delete(child);
        }
        Ok(())
    }

    fn delete(&mut self, node: usize) {
        let Some(removed) = self.nodes[node].take() else { return };
        if removed.object.is_some() {
            self.redraw_scenes();
        }
        self.ids.remove(&removed.id);
        for child in removed.children {
            self.delete(child);
        }
        // Their number can be given to another element.
        for used in [&mut self.pressed, &mut self.focus, &mut self.selecting, &mut self.sliding] {
            if *used == Some(node) {
                *used = None;
            }
        }
        if self.turning.is_some_and(|(turned, ..)| turned == node) {
            self.turning = None;
        }
        if self.tip.is_some_and(|(tip, _)| tip == node) {
            self.tip = None;
        }
        self.moved = true;
    }

    pub fn set(&mut self, id: &str, name: &str, value: &str) -> Result<(), String> {
        let index = self.find(id)?;
        if self.node(index).object.is_some() || self.node(index).scene.is_some() && Scene::ATTRIBUTES.contains(&name) {
            return self.set_in_scene(index, name, value);
        }
        let node = self.node_mut(index);
        let on = value == "true";
        match (name, node.tag) {
            ("hidden", _) if node.hidden != on => {
                node.hidden = on;
                if on && self.focus.is_some_and(|focus| self.is_inside(focus, index)) {
                    self.focus = None;
                }
            }
            ("active", _) if node.active != on => {
                node.active = on;
                return self.repaint(index);
            }
            ("disabled", _) if node.disabled != on => {
                node.disabled = on;
                return self.repaint(index);
            }
            ("text", Tag::Text) if node.text != value || node.attr("tr").is_some() => {
                node.text = value.into();
                node.attrs.retain(|(key, _)| key != "tr");
            }
            ("value", Tag::Input) if node.text != value => {
                node.text = value.into();
                node.caret = value.len();
                node.mark = node.caret;
            }
            ("value", Tag::Slider) => {
                value.parse::<f32>().ok().filter(|v| v.is_finite()).ok_or("invalid number")?;
                node.text = value.into();
                return self.repaint(index);
            }
            ("value", Tag::Progress) => {
                node.progress.1 = value.parse::<f32>().ok().filter(|v| v.is_finite()).ok_or("invalid number")?.clamp(0.0, 1.0);
                // Going back is never animated.
                node.progress.0 = node.progress.0.min(node.progress.1);
                return self.repaint(index);
            }
            ("src", Tag::Image | Tag::Skin) => {
                node.text = value.into();
            }
            // In degrees: 0 is the front.
            ("yaw", Tag::Skin) => node.view.yaw = value.parse::<f32>().ok().filter(|v| v.is_finite()).ok_or("invalid number")?.to_radians(),
            ("focus", Tag::Input) => {
                self.set_focus(Some(index));
                return Ok(());
            }
            // As if the mouse was on it.
            ("hover", _) => {
                self.layout();
                let Rect { x, y, w, h } = self.node(index).rect;
                self.mouse_moved(on.then_some(((x + w / 2.0) * self.scale, (y + h / 2.0) * self.scale)));
                return Ok(());
            }
            // Like the Enter key.
            ("submit", Tag::Input) => {
                let value = node.text.clone();
                self.emit("submit", index, value);
                return Ok(());
            }
            ("scroll", Tag::Scroll) => {
                let place = match value {
                    "start" => 0.0,
                    "end" => node.scroll.hidden,
                    _ => {
                        let shown = self.find(value)?;
                        // It can have just appeared.
                        self.layout();
                        let (list, wanted) = (self.node(index).rect, self.node(shown).rect);
                        let scroll = &self.node(index).scroll;
                        (scroll.shown + wanted.y + wanted.h / 2.0 - list.y - list.h / 2.0).clamp(0.0, scroll.hidden)
                    }
                };
                let node = self.node_mut(index);
                (node.scroll.shown, node.scroll.target) = (place, place);
                if value == "start" {
                    self.emit("top", index, String::new());
                }
            }
            ("hidden" | "active" | "disabled" | "text" | "value", _) => return Ok(()),
            _ => {
                node.attrs.retain(|(key, _)| key != name);
                node.attrs.push((name.into(), value.into()));
                let style = Style::new(&self.theme, &self.node(index).attrs)?;
                self.node_mut(index).style = style;
            }
        }
        self.moved = true;
        Ok(())
    }

    /// Nothing else in the interface moves: only the scene is drawn again.
    fn set_in_scene(&mut self, index: usize, name: &str, value: &str) -> Result<(), String> {
        let mut attrs = self.node(index).attrs.clone();
        attrs.retain(|(key, _)| key != name);
        attrs.push((name.into(), value.into()));
        let style = Style::new(&self.theme, &attrs)?;
        let node = self.node_mut(index);
        if let Some(scene) = &mut node.scene {
            scene.update(&attrs, name)?;
        }
        if let Some(object) = &mut node.object {
            object.update(&attrs)?;
        }
        (node.attrs, node.style) = (attrs, style);
        node.hidden = node.is("hidden");
        let mut scene = index;
        while self.node(scene).object.is_some() {
            scene = self.node(scene).parent;
        }
        self.redraw(scene)
    }

    fn redraw(&mut self, scene: usize) -> Result<(), String> {
        if let Some(scene) = &mut self.node_mut(scene).scene {
            scene.stale = true;
        }
        self.repaint(scene)
    }

    fn redraw_scenes(&mut self) {
        for index in 0..self.nodes.len() {
            if self.nodes[index].as_ref().is_some_and(|node| node.scene.is_some()) {
                let _ = self.redraw(index);
            }
        }
    }

    /// Value of a field.
    pub fn value(&self, id: &str) -> Result<&str, String> {
        let node = self.node(self.find(id)?);
        // A text that follows the language gives what is shown.
        Ok(node.attr("tr").map_or(&node.text, |key| self.languages.get(key)))
    }

    /// Without pixels, the picture is forgotten.
    pub fn set_picture(&mut self, name: &str, pixels: Option<Pixmap>) {
        self.pictures.remove(name);
        if let Some(pixels) = pixels {
            let skin = Skin::new(pixels.clone()).ok();
            self.pictures.insert(name.into(), Picture { pixels: Rc::new(pixels), resized: HashMap::new(), characters: HashMap::new(), skin, texture: None, character: None });
        }
        self.redraw_scenes();
        // The size of an element can depend on it.
        self.moved = true;
    }

    /// Size of a picture that has none in its style: the one of the file, in the limits of the style.
    pub fn picture_size(&self, node: usize) -> (f32, f32) {
        let node = self.node(node);
        let Some(picture) = self.pictures.get(&node.text) else { return (0.0, 0.0) };
        let (w, h) = (picture.pixels.width() as f32, picture.pixels.height() as f32);
        let fit = |max: Option<f32>, side: f32| max.map_or(1.0, |max| max / side);
        let ratio = fit(node.style.max_width, w).min(fit(node.style.max_height, h)).min(1.0);
        (w * ratio, h * ratio)
    }

    pub fn set_language(&mut self, code: &str) {
        let chosen = self.languages.choose(code);
        self.texts.set_language(chosen);
        self.moved = true;
    }

    fn repaint(&mut self, node: usize) -> Result<(), String> {
        let area = self.area(self.node(node).rect);
        self.damage = Some(self.damage.map_or(area, |damage| damage.union(area)));
        Ok(())
    }

    /// Only the middle of a character moves.
    fn repaint_moving(&mut self, index: usize) {
        let mut area = self.area(self.node(index).rect);
        if self.node(index).tag == Tag::Skin {
            let margin = (area.width() - character_width(area.height().max(0) as u32) as i32).max(0) / 2;
            area = Area { x0: area.x0 + margin - 1, x1: area.x1 - margin + 1, ..area };
        }
        self.damage = Some(self.damage.map_or(area, |damage| damage.union(area)));
    }

    pub fn repaint_all(&mut self) {
        let (w, h) = self.size;
        self.damage = Some(self.area(Rect { x: 0.0, y: 0.0, w, h }));
    }

    fn is_inside(&self, mut node: usize, container: usize) -> bool {
        while node != container && node != self.root {
            node = self.node(node).parent;
        }
        node == container
    }

    // --- Text ---

    fn font(&self, node: usize) -> Font {
        let style = &self.node(node).style;
        Font { size: style.size.unwrap_or(DEFAULT_SIZE) * self.scale, bold: style.bold, spacing: style.spacing }
    }

    fn content(&self, node: usize) -> String {
        let node = self.node(node);
        let text = match node.attr("tr") {
            Some(key) => self.languages.get(key),
            None => &node.text,
        };
        if node.style.upper { text.to_uppercase() } else { text.to_string() }
    }

    pub fn text_width(&mut self, node: usize) -> f32 {
        let (content, font) = (self.content(node), self.font(node));
        // Rounded up, or the text would not fit in its own width.
        (self.texts.shape(&content, font, None).width / self.scale).ceil()
    }

    pub fn text_height(&mut self, node: usize, width: f32) -> f32 {
        self.shaped(node, width).height / self.scale
    }

    fn shaped(&mut self, node: usize, width: f32) -> Rc<Shaped> {
        let (content, font, wrap) = (self.content(node), self.font(node), self.node(node).style.wrap);
        let width = width * self.scale;
        if wrap { self.texts.shape(&content, font, Some(width.max(1.0))) } else { self.texts.fit(&content, font, width) }
    }

    // --- Mouse and keyboard ---

    /// The element under the mouse, then its parents.
    fn path_at(&self, point: (f32, f32)) -> Vec<usize> {
        let mut path = vec![];
        self.collect(self.root, point, &mut path);
        path
    }

    fn collect(&self, node: usize, point: (f32, f32), path: &mut Vec<usize>) -> bool {
        let shown = self.node(node);
        if shown.hidden || !shown.rect.contains(point) {
            return false;
        }
        for child in shown.children.iter().rev() {
            if self.collect(*child, point, path) {
                path.push(node);
                return true;
            }
        }
        // An empty layer lets the mouse reach what is under it.
        let solid = shown.clickable || shown.reveals || shown.attr("tip").is_some() || shown.is("block") || shown.is("drag") || matches!(shown.tag, Tag::Input | Tag::Slider | Tag::Skin | Tag::Text | Tag::Icon | Tag::Image)
            || shown.turns()
            || shown.scroll.hidden > 0.0 // the wheel also works between its lines
            || shown.style.background.normal.is_some();
        if solid || node == self.root {
            path.push(node);
        }
        solid
    }

    fn clickable_at(&self, point: (f32, f32)) -> Option<usize> {
        for node in self.path_at(point) {
            let shown = self.node(node);
            if shown.clickable || matches!(shown.tag, Tag::Input | Tag::Slider) {
                return Some(node).filter(|_| !shown.disabled);
            }
            if shown.is("block") {
                return None;
            }
        }
        None
    }

    /// The mouse can move the window from here.
    pub fn is_handle(&self) -> bool {
        let Some(mouse) = self.mouse else { return false };
        if self.clickable_at(mouse).is_some() {
            return false;
        }
        let path = self.path_at(mouse);
        path.iter().take_while(|node| !self.node(**node).turns()).any(|node| self.node(*node).is("drag"))
    }

    pub fn is_pointing(&self) -> bool {
        self.mouse.and_then(|mouse| self.clickable_at(mouse)).is_some_and(|node| self.node(node).tag != Tag::Input)
    }

    /// In real pixels, or None when the mouse leaves.
    pub fn mouse_moved(&mut self, point: Option<(f32, f32)>) {
        self.mouse = point.map(|(x, y)| (x / self.scale, y / self.scale));
        if let (Some((node, x, y)), Some(mouse)) = (self.turning, self.mouse) {
            let (right, down) = ((mouse.0 - x) * 0.012, (mouse.1 - y) * 0.008);
            let turned = self.node_mut(node);
            if let Some(scene) = &mut turned.scene {
                scene.turn(right, down);
            }
            turned.view.yaw += right;
            turned.view.pitch = (turned.view.pitch + down).clamp(-0.6, 0.6);
            self.turning = Some((node, mouse.0, mouse.1));
            let _ = self.repaint(node);
        }
        if let (Some(field), Some(mouse)) = (self.selecting, self.mouse) {
            self.node_mut(field).caret = self.caret_at(field, mouse.0);
            self.caret_time = 0.0;
            let _ = self.repaint(field);
        }
        if let (Some(slider), Some(mouse)) = (self.sliding, self.mouse) {
            self.slide(slider, mouse.0);
        }
        self.update_hover();
    }

    /// Moves the knob of a slider under the mouse, on the nearest step.
    fn slide(&mut self, slider: usize, x: f32) {
        let node = self.node(slider);
        let (min, max) = node.limits();
        let step = node.number("step", 1.0).max(f32::MIN_POSITIVE);
        let ratio = ((x - node.rect.x - KNOB / 2.0) / (node.rect.w - KNOB).max(1.0)).clamp(0.0, 1.0);
        let value = (min + ((max - min) * ratio / step).round() * step).min(max).to_string();
        if value != node.text {
            self.node_mut(slider).text = value.clone();
            let _ = self.repaint(slider);
            self.emit("change", slider, value);
        }
    }

    /// Place in the text of a field.
    fn caret_at(&mut self, field: usize, x: f32) -> usize {
        let font = self.font(field);
        let node = self.node(field);
        let x = (x - node.rect.x - node.style.padding[3]) * self.scale + node.shift;
        let text = node.text.clone();
        self.texts.shape(&text, font, None).index_at(x)
    }

    fn update_hover(&mut self) {
        let path = self.mouse.map(|mouse| self.path_at(mouse)).unwrap_or_default();
        for node in self.nodes.iter_mut().flatten() {
            node.hovered = false;
        }
        let tip = path.iter().copied().find(|node| self.node(*node).attr("tip").is_some());
        if tip != self.tip.map(|(node, _)| node) {
            self.tip = tip.map(|node| (node, 0.0));
            self.repaint_tip();
        }
        for node in path {
            let shown = self.node_mut(node);
            shown.hovered = !shown.disabled;
        }
    }

    /// Where the tip was painted.
    fn repaint_tip(&mut self) {
        if let Some(area) = self.tip_area.take() {
            self.damage = Some(self.damage.map_or(area, |damage| damage.union(area)));
        }
    }

    pub fn mouse_pressed(&mut self) {
        let Some(mouse) = self.mouse else { return };
        self.pressed = self.clickable_at(mouse);
        let field = self.pressed.filter(|node| self.node(*node).tag == Tag::Input);
        self.set_focus(field);
        if let Some(field) = field {
            let caret = self.caret_at(field, mouse.0);
            let node = self.node_mut(field);
            (node.caret, node.mark) = (caret, caret);
        }
        self.selecting = field;
        self.sliding = self.pressed.filter(|node| self.node(*node).tag == Tag::Slider);
        if let Some(slider) = self.sliding {
            self.slide(slider, mouse.0);
        }
        if self.pressed.is_none() {
            let top = self.path_at(mouse).first().copied();
            self.turning = top.filter(|node| self.node(*node).turns()).map(|node| (node, mouse.0, mouse.1));
        }
    }

    pub fn mouse_released(&mut self) {
        self.turning = None;
        self.selecting = None;
        self.sliding = None;
        let Some(pressed) = self.pressed.take() else { return };
        if self.mouse.and_then(|mouse| self.clickable_at(mouse)) == Some(pressed) && self.node(pressed).clickable {
            self.emit("click", pressed, String::new());
        }
    }

    /// Clicks in the middle of an element, like the mouse: another one can be in front.
    pub fn click(&mut self, id: &str) -> Result<(), String> {
        let node = self.find(id)?;
        self.frame();
        let Rect { x, y, w, h } = self.node(node).rect;
        self.mouse_moved(Some(((x + w / 2.0) * self.scale, (y + h / 2.0) * self.scale)));
        self.mouse_pressed();
        if self.pressed != Some(node) {
            return Err(format!("element \"{id}\" cannot be clicked"));
        }
        self.mouse_released();
        Ok(())
    }

    pub fn right_clicked(&mut self) {
        if let Some(node) = self.mouse.and_then(|mouse| self.clickable_at(mouse)) {
            self.emit("menu", node, String::new());
        }
    }

    pub fn wheel(&mut self, notches: f32) {
        let Some(mouse) = self.mouse else { return };
        let scrolled = self.path_at(mouse).into_iter().find(|node| self.node(*node).scroll.hidden > 0.0);
        if let Some(node) = scrolled {
            let scroll = &mut self.node_mut(node).scroll;
            scroll.target = (scroll.target - notches * SCROLL_STEP).clamp(0.0, scroll.hidden);
            if notches > 0.0 && scroll.target == 0.0 {
                self.emit("top", node, String::new());
            }
        }
    }

    fn set_focus(&mut self, field: Option<usize>) {
        for node in [self.focus, field].into_iter().flatten() {
            let _ = self.repaint(node);
        }
        self.focus = field;
        self.caret_time = 0.0;
        if let Some(field) = field {
            let node = self.node_mut(field);
            node.caret = node.text.len();
            node.mark = node.caret;
        }
    }

    pub fn is_writing(&self) -> bool {
        self.focus.is_some()
    }

    fn emit(&mut self, kind: &'static str, node: usize, value: String) {
        self.events.push(Event { kind, id: self.node(node).id.clone(), value });
    }

    pub fn typed(&mut self, text: &str) {
        let Some(field) = self.focus else { return };
        let node = self.node_mut(field);
        let max: usize = node.attr("max").and_then(|max| max.parse().ok()).unwrap_or(1000);
        let kept = node.text.chars().count() - node.text[node.selected()].chars().count();
        // A field has one line.
        let text = text.replace("\r\n", " ").replace(['\n', '\t'], " ");
        let text: String = text.chars().filter(|c| !c.is_control()).take(max.saturating_sub(kept)).collect();
        if !text.is_empty() {
            node.write(&text);
            self.changed(field);
        }
    }

    fn changed(&mut self, field: usize) {
        self.caret_time = 0.0;
        let _ = self.repaint(field);
        self.emit("change", field, self.node(field).text.clone());
    }

    /// What is selected in the field, removed from it if it is cut.
    pub fn copied(&mut self, cut: bool) -> Option<String> {
        let field = self.focus?;
        let node = self.node_mut(field);
        let text = node.text[node.selected()].to_string();
        if cut && !text.is_empty() {
            node.write("");
            self.changed(field);
        }
        Some(text).filter(|text| !text.is_empty())
    }

    pub fn select_all(&mut self) {
        let Some(field) = self.focus else { return };
        let node = self.node_mut(field);
        (node.mark, node.caret) = (0, node.text.len());
        let _ = self.repaint(field);
    }

    /// With `select`, moving the caret changes what is selected.
    pub fn key(&mut self, key: Key, select: bool) {
        let Some(field) = self.focus else {
            if key == Key::Escape {
                self.emit("escape", self.root, String::new());
            }
            return;
        };
        let node = self.node_mut(field);
        let before = node.text[..node.caret].chars().next_back().map_or(0, char::len_utf8);
        let after = node.text[node.caret..].chars().next().map_or(0, char::len_utf8);
        let selected = node.selected();
        match key {
            Key::Enter => {
                let value = node.text.clone();
                return self.emit("submit", field, value);
            }
            Key::Escape => {
                self.set_focus(None);
                return self.emit("escape", self.root, String::new());
            }
            Key::Backspace | Key::Delete => {
                if selected.is_empty() {
                    node.mark = if key == Key::Delete { node.caret + after } else { node.caret - before };
                }
                if !node.selected().is_empty() {
                    node.write("");
                    return self.changed(field);
                }
            }
            Key::Left if !select && !selected.is_empty() => node.caret = selected.start,
            Key::Right if !select && !selected.is_empty() => node.caret = selected.end,
            Key::Left => node.caret -= before,
            Key::Right => node.caret += after,
            Key::Home => node.caret = 0,
            Key::End => node.caret = node.text.len(),
        }
        if !select {
            node.mark = node.caret;
        }
        self.caret_time = 0.0;
        let _ = self.repaint(field);
    }

    // --- Drawing ---

    pub fn resize(&mut self, width: u32, height: u32, scale: f32) {
        self.scale = scale;
        self.size = (width as f32 / scale, height as f32 / scale);
        if self.frame.as_ref().is_none_or(|frame| (frame.width(), frame.height()) != (width, height)) {
            self.frame = Pixmap::new(width.max(1), height.max(1));
        }
        self.moved = true;
    }

    /// Advances the animations. Returns the time before the next frame, or None if nothing moves.
    pub fn tick(&mut self, seconds: f32, focused: bool) -> Option<f32> {
        let mut moving = false;
        let mut slow = false;
        self.skin_time += seconds;
        let skins = self.skin_time >= SKIN_SECONDS * 0.9;
        let skin_seconds = std::mem::replace(&mut self.skin_time, 0.0);
        if !skins {
            self.skin_time = skin_seconds;
        }
        for index in 0..self.nodes.len() {
            let Some(node) = self.nodes[index].as_mut() else { continue };
            let target = if node.hovered { 1.0 } else { 0.0 };
            let mut repaint = false;
            if node.hover != target {
                let step = seconds / HOVER_SECONDS;
                node.hover = if target > node.hover { (node.hover + step).min(1.0) } else { (node.hover - step).max(0.0) };
                repaint = node.clickable || node.style.background.hover.is_some() || node.style.border.hover.is_some() || node.reveals;
                moving |= repaint && node.hover != target;
            }
            if node.progress.0 != node.progress.1 {
                let left = node.progress.1 - node.progress.0;
                node.progress.0 = if left.abs() < 0.002 { node.progress.1 } else { node.progress.0 + left * (seconds / 0.15).min(1.0) };
                repaint = true;
                moving = true;
            }
            if node.scroll.shown != node.scroll.target {
                let left = node.scroll.target - node.scroll.shown;
                node.scroll.shown = if left.abs() < 0.5 { node.scroll.target } else { node.scroll.shown + left * (seconds / SCROLL_SECONDS).min(1.0) };
                self.moved = true;
                moving = true;
            }
            // The character only walks for someone who looks at it.
            if node.moves() && focused {
                let visible = self.is_shown(index);
                if visible {
                    slow = true;
                    if skins {
                        self.node_mut(index).view.time += skin_seconds.min(0.1);
                        repaint = true;
                    }
                }
            }
            if self.node(index).tag == Tag::Scene && focused && self.stage.animates() && self.is_shown(index) && self.scene_moves(index) {
                slow = true;
                if skins {
                    self.advance(index, skin_seconds.min(0.1));
                    let _ = self.redraw(index);
                }
            }
            if repaint {
                self.repaint_moving(index);
            }
        }
        if let Some((node, time)) = self.tip.filter(|(_, time)| *time < TIP_SECONDS + HOVER_SECONDS) {
            self.tip = Some((node, time + seconds));
            if time + seconds > TIP_SECONDS {
                self.repaint_tip();
                let area = self.tip_place(node).0;
                self.damage = Some(self.damage.map_or(area, |damage| damage.union(area)));
            }
            moving = true;
        }
        if let Some(field) = self.focus.filter(|_| focused) {
            let before = self.caret_shown();
            self.caret_time += seconds;
            if before != self.caret_shown() {
                let _ = self.repaint(field);
            }
            slow = true;
        }
        if self.moved || moving {
            Some(1.0 / 60.0)
        } else {
            slow.then_some(SKIN_SECONDS)
        }
    }

    fn scene_moves(&self, index: usize) -> bool {
        let node = self.node(index);
        !node.hidden && (node.object.as_ref().is_some_and(|object| object.moves()) || node.children.iter().any(|child| self.scene_moves(*child)))
    }

    fn advance(&mut self, index: usize, seconds: f32) {
        if let Some(object) = &mut self.node_mut(index).object {
            object.advance(seconds);
        }
        for child in self.node(index).children.clone() {
            self.advance(child, seconds);
        }
    }

    fn is_shown(&self, mut node: usize) -> bool {
        loop {
            if self.node(node).hidden {
                return false;
            }
            if node == self.root {
                return true;
            }
            node = self.node(node).parent;
        }
    }

    fn caret_shown(&self) -> bool {
        (self.caret_time / CARET_SECONDS) as u32 % 2 == 0
    }

    fn area(&self, rect: Rect) -> Area {
        let pixel = |value: f32| (value * self.scale).round() as i32;
        Area { x0: pixel(rect.x), y0: pixel(rect.y), x1: pixel(rect.x + rect.w), y1: pixel(rect.y + rect.h) }
    }

    pub fn needs_frame(&self) -> bool {
        self.moved || self.damage.is_some()
    }

    /// The size of the content may be different.
    pub fn needs_layout(&self) -> bool {
        self.moved
    }

    /// Paints what changed. Returns the whole picture of the window and the area painted.
    pub fn frame(&mut self) -> Option<(&Pixmap, Area)> {
        if std::mem::take(&mut self.moved) {
            self.layout();
            self.update_hover();
            self.repaint_all();
        }
        let mut frame = self.frame.take()?;
        let whole = Area { x0: 0, y0: 0, x1: frame.width() as i32, y1: frame.height() as i32 };
        let damage = self.damage.take().map(|damage| damage.intersect(whole)).filter(|damage| !damage.is_empty());
        if let Some(mut painter) = damage.and_then(|damage| Painter::with(damage, std::mem::take(&mut self.memory))) {
            let color = self.theme.color("text").unwrap_or(Color { r: 1.0, g: 1.0, b: 1.0, a: 1.0 });
            self.paint(self.root, &mut painter, Look { color, opacity: 1.0, hover: 0.0, active: false });
            self.paint_tip(&mut painter);
            if self.cut_corners {
                painter.cut_corners(whole, self.window_radius().map(|radius| radius * self.scale));
            }
            copy(&painter.pixels, painter.area, &mut frame, whole);
            self.memory = painter.pixels.take();
        }
        self.frame = Some(frame);
        Some((self.frame.as_ref()?, damage?))
    }

    pub fn window_radius(&self) -> [f32; 4] {
        self.screen().map_or([0.0; 4], |screen| self.node(screen).style.radius)
    }

    /// First element of the first file.
    fn screen(&self) -> Option<usize> {
        self.node(self.root).children.first().copied()
    }

    fn paint(&mut self, index: usize, painter: &mut Painter, mut look: Look) {
        let node = self.node(index);
        let area = self.area(node.rect);
        if node.hidden || area.intersect(painter.area).is_empty() {
            return;
        }
        let style = &node.style;
        // The content of a button changes with the button.
        if node.clickable || style.background.hover.is_some() {
            look.hover = node.hover;
            look.active = node.active;
        }
        look.active |= node.active;
        if style.reveal {
            look.opacity *= self.node(node.parent).hover;
        }
        look.opacity *= style.opacity.unwrap_or(1.0) * if node.disabled { 0.45 } else { 1.0 };
        look.color = style.color.get(look.hover, look.active).unwrap_or(look.color);
        // Everything in the window is cut, not only this background.
        let radius = if Some(index) == self.screen() { [0.0; 4] } else { style.radius.map(|r| r * self.scale) };
        let thin = self.scale.round().max(1.0);
        if let Some(color) = style.background.get(look.hover, look.active) {
            painter.fill(area, radius, color.fade(look.opacity));
        }
        let border = style.border.get(look.hover, look.active);
        let line = style.line;
        match (line, border) {
            (Some(side), Some(color)) => {
                let thin = thin as i32;
                let side = match side {
                    "top" => Area { y1: area.y0 + thin, ..area },
                    "bottom" => Area { y0: area.y1 - thin, ..area },
                    "left" => Area { x1: area.x0 + thin, ..area },
                    _ => Area { x0: area.x1 - thin, ..area },
                };
                painter.fill(side, [0.0; 4], color.fade(look.opacity));
            }
            (None, Some(color)) => painter.outline(area, radius, thin, color.fade(look.opacity)),
            _ => {}
        }
        match node.tag {
            Tag::Text => self.paint_text(index, painter, look),
            Tag::Icon => {
                if let Some(icon) = node.attr("name").and_then(|name| self.icons.get(name)) {
                    let size = area.width().min(area.height()) as f32;
                    let (x, y) = ((area.x0 - painter.area.x0) as f32, (area.y0 - painter.area.y0) as f32);
                    icon.draw(&mut painter.pixels, &ink(look.color.fade(look.opacity)), x, y, size, node.style.stroke);
                }
            }
            Tag::Image => self.paint_image(index, painter, area, look),
            Tag::Input => self.paint_input(index, painter, area, look),
            Tag::Progress => {
                let width = (area.width() as f32 * node.progress.0) as i32;
                painter.fill(Area { x1: area.x0 + width, ..area }, radius, look.color.fade(look.opacity));
            }
            Tag::Slider => {
                let (min, max) = node.limits();
                let value = node.text.parse().unwrap_or(min);
                let ratio = ((value - min) / (max - min).max(f32::MIN_POSITIVE)).clamp(0.0, 1.0);
                let Rect { x, y, w, h } = node.rect;
                let (knob, middle) = (x + (w - KNOB) * ratio, y + h / 2.0);
                let line = |x: f32, w: f32| Rect { x, y: middle - 2.0, w, h: 4.0 };
                let round = [2.0 * self.scale; 4];
                painter.fill(self.area(line(x, w)), round, look.color.fade(0.14 * look.opacity));
                painter.fill(self.area(line(x, knob - x + KNOB / 2.0)), round, look.color.fade(look.opacity));
                let knob = self.area(Rect { x: knob, y: middle - KNOB / 2.0, w: KNOB, h: KNOB });
                painter.fill(knob, [KNOB / 2.0 * self.scale; 4], look.color.fade(look.opacity));
            }
            Tag::Skin => self.paint_skin(index, painter, area, look.opacity),
            Tag::Scene => return self.paint_scene(index, painter, area, look.opacity),
            Tag::Spinner => painter.spinner(area, node.view.time * 0.5, look.color.fade(look.opacity)),
            Tag::Scroll => {
                let children = node.children.clone();
                painter.clipped(area, |inner| {
                    for child in children {
                        self.paint(child, inner, look);
                    }
                });
                self.paint_bar(index, painter, look);
                return;
            }
            _ => {}
        }
        for child in self.node(index).children.clone() {
            self.paint(child, painter, look);
        }
    }

    /// Above the element, or under it at the top of the window.
    fn tip_place(&mut self, node: usize) -> (Area, Rc<Shaped>) {
        let rect = self.node(node).rect;
        let key = self.node(node).attr("tip").unwrap_or("").to_string();
        let content = self.languages.get(&key).to_string();
        let shaped = self.texts.shape(&content, Font { size: TIP_SIZE * self.scale, bold: false, spacing: 0.0 }, None);
        let (w, h) = (shaped.width / self.scale + 18.0, shaped.height / self.scale + 12.0);
        let x = (rect.x + (rect.w - w) / 2.0).min(self.size.0 - w - 6.0).max(6.0);
        let y = if rect.y - h - 5.0 < 6.0 { rect.y + rect.h + 5.0 } else { rect.y - h - 5.0 };
        (self.area(Rect { x, y, w, h }), shaped)
    }

    fn paint_tip(&mut self, painter: &mut Painter) {
        let Some((node, time)) = self.tip.filter(|(_, time)| *time > TIP_SECONDS) else { return };
        let opacity = ((time - TIP_SECONDS) / HOVER_SECONDS).min(1.0);
        let (area, shaped) = self.tip_place(node);
        let color = |name: &str, default: &str| self.theme.color(name).or_else(|| Color::parse(default)).map(|color| color.fade(opacity));
        let (Some(background), Some(line), Some(ink)) = (color("tip", "#27272A"), color("tip-line", "#FFFFFF1A"), color("text", "#FFFFFF")) else { return };
        let radius = [6.0 * self.scale; 4];
        painter.fill(area, radius, background);
        painter.outline(area, radius, self.scale.round().max(1.0), line);
        let (x, y) = ((area.x0 - painter.area.x0) as f32, (area.y0 - painter.area.y0) as f32 + ((area.height() as f32 - shaped.height) / 2.0).round());
        self.texts.draw(&mut painter.pixels, &shaped, x, y, area.width() as f32, Align::Center, ink);
        self.tip_area = Some(area);
    }

    fn paint_text(&mut self, index: usize, painter: &mut Painter, look: Look) {
        let (rect, style) = (self.node(index).rect, self.node(index).style.clone());
        let [top, right, bottom, left] = style.padding;
        let inner = Rect { x: rect.x + left, y: rect.y + top, w: rect.w - left - right, h: rect.h - top - bottom };
        let shaped = self.shaped(index, inner.w);
        let area = self.area(inner);
        let y = area.y0 as f32 + ((area.height() as f32 - shaped.height) / 2.0).max(0.0).round();
        let (x, y) = ((area.x0 - painter.area.x0) as f32, y - painter.area.y0 as f32);
        self.texts.draw(&mut painter.pixels, &shaped, x, y, area.width() as f32, style.text_align, look.color.fade(look.opacity));
    }

    fn paint_skin(&mut self, index: usize, painter: &mut Painter, area: Area, opacity: f32) {
        let node = self.nodes[index].as_ref().expect("removed element");
        let cape = node.attr("cape").and_then(|name| self.pictures.get(name)).map(|picture| picture.pixels.clone());
        let Some(picture) = self.pictures.get_mut(&node.text) else { return };
        let Some(skin) = &picture.skin else { return };
        let (w, h) = (area.width().max(1) as u32, area.height().max(1) as u32);
        let size = (w.min(character_width(h)), h);
        let view = &node.view;
        let drawn = if node.turns() || cape.is_some() {
            let walk = if node.turns() { (view.time * 3.4).sin() } else { 0.25 };
            skin.render(cape.as_deref(), size.0, size.1, view.yaw, view.pitch, walk).map(Rc::new)
        } else {
            if !picture.characters.contains_key(&size) {
                picture.characters.clear();
                picture.characters.extend(skin.render(None, size.0, size.1, view.yaw, view.pitch, 0.25).map(|drawn| (size, Rc::new(drawn))));
            }
            picture.characters.get(&size).cloned()
        };
        if let Some(drawn) = drawn {
            painter.picture(&drawn, area.x0 + (w - size.0) as i32 / 2, area.y0, opacity, false);
        }
    }

    fn paint_scene(&mut self, index: usize, painter: &mut Painter, area: Area, opacity: f32) {
        let (w, h) = (area.width().max(1) as u32, area.height().max(1) as u32);
        let shot = match &self.node(index).scene {
            Some(scene) if scene.stale || scene.drawn.as_ref().is_none_or(|drawn| (drawn.width(), drawn.height()) != (w, h)) => {
                let mut parts = vec![];
                for child in self.node(index).children.clone() {
                    self.collect_parts(child, Mat4::IDENTITY, 1.0, &mut parts);
                }
                self.node(index).scene.as_ref().map(|scene| scene.shot(w, h, parts))
            }
            _ => None,
        };
        let Some(scene) = self.nodes[index].as_mut().and_then(|node| node.scene.as_mut()) else { return };
        if let Some(shot) = shot {
            scene.drawn = self.stage.draw(&shot, w, h, scene.drawn.take());
            scene.stale = false;
        }
        if let Some(drawn) = &scene.drawn {
            painter.picture(drawn, area.x0, area.y0, opacity, false);
        }
    }

    /// Everything to draw for an object and its children.
    fn collect_parts(&mut self, index: usize, parent: Mat4, opacity: f32, parts: &mut Vec<Part>) {
        let node = self.nodes[index].as_ref().expect("removed element");
        let (Some(object), Tag::Object(shape), false) = (&node.object, node.tag, node.hidden) else { return };
        let transform = parent * object.transform();
        let opacity = opacity * node.style.opacity.unwrap_or(1.0);
        let color = node.style.color.normal.unwrap_or(Color { r: 1.0, g: 1.0, b: 1.0, a: 1.0 }).fade(opacity);
        let tint = |own: Color| Color { r: own.r * color.r, g: own.g * color.g, b: own.b * color.b, a: own.a * color.a };
        let name = node.attr("src").unwrap_or("");
        match shape {
            Shape::Model => {
                for piece in self.models.get(name).cloned().iter().flat_map(|pieces| pieces.iter()) {
                    let part = &piece.part;
                    let texture = piece.picture.as_ref().map_or(part.texture.clone(), |name| texture(&mut self.pictures, name));
                    parts.push(Part { texture, color: tint(part.color), transform: transform * part.transform, ..part.clone() });
                }
            }
            Shape::Character => {
                let Some(picture) = self.pictures.get_mut(name) else { return };
                if let (None, Some(skin)) = (&picture.character, &picture.skin) {
                    picture.character = Some(Rc::new((skin.texture(), skin.limbs())));
                }
                if let Some(character) = &picture.character {
                    parts.extend(character.1.iter().map(|limb| Part {
                        mesh: limb.mesh.clone(),
                        texture: Some(character.0.clone()),
                        color,
                        pixelated: true,
                        transform: transform * limb.transform(object.step()),
                    }));
                }
            }
            _ => {
                if let Some(mesh) = self.stage.shape(shape) {
                    let texture = node.attr("texture").and_then(|name| texture(&mut self.pictures, name));
                    parts.push(Part { mesh, texture, color, pixelated: node.style.pixelated, transform });
                }
            }
        }
        for child in self.node(index).children.clone() {
            self.collect_parts(child, transform, opacity, parts);
        }
    }

    fn paint_image(&mut self, index: usize, painter: &mut Painter, area: Area, look: Look) {
        let style = &self.node(index).style;
        let (pixelated, cover, mask, multiply, fade) = (style.pixelated, style.cover, style.mask, style.multiply, style.fade);
        let [middle_x, middle_y, closer] = style.crop.unwrap_or([0.5, 0.5, 1.0]);
        let part = style.part;
        let radius = style.radius.map(|r| r * self.scale);
        let name = self.node(index).text.clone();
        let Some(picture) = self.pictures.get_mut(&name) else { return };
        let source = match part {
            None => picture.pixels.clone(),
            Some([x, y, w, h, all]) => {
                let unit = picture.pixels.width() as f32 / all;
                let [x, y, w, h] = [x, y, w, h].map(|side| (side * unit).round() as i32);
                let Some(pixels) = tiny_skia::IntRect::from_xywh(x, y, w.max(1) as u32, h.max(1) as u32).and_then(|rect| picture.pixels.clone_rect(rect)) else { return };
                Rc::new(pixels)
            }
        };
        // Keeps the proportions.
        let (across, down) = (area.width() as f32 / source.width() as f32, area.height() as f32 / source.height() as f32);
        let ratio = if cover { across.max(down) * closer } else { across.min(down) };
        let side = |pixels: u32| ((pixels as f32 * ratio).round() as u32).max(1);
        let full = (side(source.width()), side(source.height()));
        let size = if cover { (area.width().max(1) as u32, area.height().max(1) as u32) } else { full };
        if !picture.resized.contains_key(&size) {
            // The same picture can be shown at a few sizes, like the logo.
            if picture.resized.len() > 4 {
                picture.resized.clear();
            }
            let Some(mut resized) = resize(&source, full.0, full.1, pixelated) else { return };
            if size != full {
                let whole = Area { x0: 0, y0: 0, x1: size.0 as i32, y1: size.1 as i32 };
                let Some(pixels) = Pixmap::new(size.0, size.1) else { return };
                let mut painter = Painter { pixels, area: whole };
                let start = |visible: u32, full: u32, middle: f32| (visible as f32 / 2.0 - full as f32 * middle).round().clamp(visible.min(full) as f32 - full as f32, 0.0) as i32;
                painter.picture(&resized, start(size.0, full.0, middle_x), start(size.1, full.1, middle_y), 1.0, false);
                resized = painter.pixels;
            }
            if fade > 0.0 {
                let (width, height) = (size.0 as usize, size.1 as f32);
                for (i, pixel) in resized.pixels_mut().iter_mut().enumerate() {
                    // From the middle to the bottom.
                    let light = 1.0 - fade * ((i / width) as f32 / height * 2.0 - 1.0).max(0.0);
                    let part = |value: u8| (value as f32 * light) as u8;
                    *pixel = PremultipliedColorU8::from_rgba(part(pixel.red()), part(pixel.green()), part(pixel.blue()), pixel.alpha()).unwrap_or(*pixel);
                }
            }
            if radius != [0.0; 4] {
                let whole = Area { x0: 0, y0: 0, x1: size.0 as i32, y1: size.1 as i32 };
                let mut painter = Painter { pixels: resized, area: whole };
                painter.cut_corners(whole, radius);
                resized = painter.pixels;
            }
            picture.resized.insert(size, Rc::new(resized));
        }
        let x = area.x0 + (area.width() - size.0 as i32) / 2;
        let y = area.y0 + (area.height() - size.1 as i32) / 2;
        if mask {
            let mut tinted = (*picture.resized[&size]).clone();
            for pixel in tinted.pixels_mut() {
                let alpha = pixel.alpha();
                let part = |value: f32| (value * alpha as f32) as u8;
                *pixel = PremultipliedColorU8::from_rgba(part(look.color.r), part(look.color.g), part(look.color.b), alpha).unwrap_or(*pixel);
            }
            painter.picture(&tinted, x, y, look.opacity, false);
        } else {
            painter.picture(&picture.resized[&size], x, y, look.opacity, multiply);
        }
    }

    fn paint_input(&mut self, index: usize, painter: &mut Painter, area: Area, look: Look) {
        let focused = self.focus == Some(index);
        let font = self.font(index);
        let node = self.node(index);
        let [_, right, _, left] = node.style.padding.map(|p| p * self.scale);
        let inner = Area { x0: area.x0 + left as i32, x1: area.x1 - right as i32, ..area };
        let empty = node.text.is_empty();
        let content: Cow<str> = match node.attr("placeholder") {
            Some(key) if empty => self.languages.get(key).to_string().into(),
            _ => node.text.clone().into(),
        };
        let (before, marked, shift) = (node.text[..node.caret].to_string(), node.text[..node.mark].to_string(), node.shift);
        let caret = self.texts.shape(&before, font, None).width;
        let mark = self.texts.shape(&marked, font, None).width;
        let shaped = self.texts.shape(&content, font, None);
        // Follows the caret in a long text.
        let width = inner.width() as f32 - 4.0;
        let shift = shift.min(caret).max(caret - width).min((shaped.width - width).max(0.0));
        self.node_mut(index).shift = shift;
        let color = look.color.fade(look.opacity * if empty { 0.5 } else { 1.0 });
        let shown = focused && self.caret_shown();
        let texts = &mut self.texts;
        let thin = self.scale.round().max(1.0) as i32;
        painter.clipped(inner, |painter| {
            let x = (inner.x0 - painter.area.x0) as f32 - shift;
            let y = (inner.y0 - painter.area.y0) as f32 + ((inner.height() as f32 - shaped.height) / 2.0).round();
            let place = |x: f32| inner.x0 + (x - shift) as i32;
            let half = (font.size * 0.62) as i32;
            let middle = (inner.y0 + inner.y1) / 2;
            if focused && caret != mark {
                let selected = Area { x0: place(caret.min(mark)), x1: place(caret.max(mark)), y0: middle - half, y1: middle + half };
                painter.fill(selected, [0.0; 4], look.color.fade(0.25 * look.opacity));
            }
            texts.draw(&mut painter.pixels, &shaped, x, y, 0.0, Align::Start, color);
            if shown {
                let x = place(caret);
                painter.fill(Area { x0: x, x1: x + thin, y0: middle - half, y1: middle + half }, [0.0; 4], look.color);
            }
        });
    }

    fn paint_bar(&mut self, index: usize, painter: &mut Painter, look: Look) {
        let node = self.node(index);
        let (rect, scroll) = (node.rect, &node.scroll);
        if scroll.hidden <= 0.0 {
            return;
        }
        let height = (rect.h * rect.h / (rect.h + scroll.hidden)).max(24.0);
        let y = rect.y + (rect.h - height) * scroll.shown / scroll.hidden;
        let bar = self.area(Rect { x: rect.x + rect.w - 4.0, y, w: 4.0, h: height });
        painter.fill(bar, [2.0 * self.scale; 4], look.color.fade(0.16 * look.opacity));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ui(xml: &str) -> Ui {
        let xml = xml.to_string();
        let mut ui = Ui::new();
        ui.load("test.xml", &|_| Some(xml.clone().into_bytes())).unwrap();
        ui.resize(200, 100, 1.0);
        ui.frame();
        ui
    }

    fn rect(ui: &Ui, id: &str) -> (f32, f32, f32, f32) {
        let r = ui.node(ui.ids[id]).rect;
        (r.x, r.y, r.w, r.h)
    }

    fn click(ui: &mut Ui, x: f32, y: f32) -> Option<String> {
        ui.mouse_moved(Some((x, y)));
        ui.mouse_pressed();
        ui.mouse_released();
        ui.events.pop().map(|event| event.id)
    }

    #[test]
    fn shares_the_space() {
        let ui = ui(r#"<row padding="10" gap="5" align="stretch"><stack id="a" width="45"/><stack id="b" grow="1"/><stack id="c" grow="2"/></row>"#);
        assert_eq!(rect(&ui, "a"), (10.0, 10.0, 45.0, 80.0));
        assert_eq!(rect(&ui, "b"), (60.0, 10.0, 125.0 / 3.0, 80.0));
        assert_eq!(rect(&ui, "c").2, 250.0 / 3.0);
    }

    #[test]
    fn cuts_the_corners_of_the_window() {
        let mut ui = ui(r##"<stack background="#FF0000" radius="12"><stack id="veil" background="#0000FF"/></stack>"##);
        let alpha = |x, y| ui.frame.as_ref().unwrap().pixel(x, y).unwrap().alpha();
        assert_eq!([alpha(0, 0), alpha(199, 0), alpha(199, 99), alpha(0, 99)], [0; 4]);
        assert_eq!([alpha(100, 0), alpha(0, 50), alpha(12, 12), alpha(100, 50)], [255; 4]);
        assert!((1..255).contains(&alpha(3, 4)) || (1..255).contains(&alpha(4, 3)) || (1..255).contains(&alpha(3, 3)));
        ui.cut_corners = false;
        ui.resize(200, 100, 1.0);
        ui.frame();
        assert_eq!(ui.frame.as_ref().unwrap().pixel(0, 0).unwrap().alpha(), 255);
    }

    #[test]
    fn margins_do_not_reduce_a_size() {
        let ui = ui(r#"<stack><stack id="a" place="right bottom" width="40" height="30" margin="0 16 8 0"/></stack>"#);
        assert_eq!(rect(&ui, "a"), (144.0, 62.0, 40.0, 30.0));
    }

    #[test]
    fn cropped_picture() {
        let mut ui = ui(r#"<stack><image id="i" src="p" fit="cover" pixelated="true" width="20" height="20" place="left top"/></stack>"#);
        // Red, green, then blue.
        let mut picture = Pixmap::new(6, 2).unwrap();
        for (i, pixel) in picture.pixels_mut().iter_mut().enumerate() {
            let part = |color: usize| if i % 6 / 2 == color { 255 } else { 0 };
            *pixel = PremultipliedColorU8::from_rgba(part(0), part(1), part(2), 255).unwrap();
        }
        let mut shown = |crop: &str, fade: &str| {
            ui.set_picture("p", Some(picture.clone()));
            ui.set("i", "crop", crop).unwrap();
            ui.set("i", "fade", fade).unwrap();
            ui.repaint_all();
            let frame = ui.frame().unwrap().0;
            [(1, 1), (18, 18)].map(|(x, y)| frame.pixel(x, y).map(|p| (p.red(), p.green(), p.blue())).unwrap())
        };
        assert_eq!(shown("0.5 0.5 1", "0"), [(0, 255, 0); 2]);
        assert_eq!(shown("0 0 1", "0"), [(255, 0, 0); 2]);
        assert_eq!(shown("1 1 2", "0"), [(0, 0, 255); 2]);
        let [top, bottom] = shown("1 1 2", "1");
        assert!(top.2 == 255 && bottom.2 < 60);
        assert!(ui.set("i", "crop", "0.5 0.5").is_err() && ui.set("i", "crop", "0 0 0").is_err());
    }

    #[test]
    fn part_of_a_picture() {
        let mut ui = ui(r#"<stack><image id="i" src="p" part="1 0 1 1 2" width="20" height="20" place="left top"/></stack>"#);
        let mut picture = Pixmap::new(8, 4).unwrap();
        for (i, pixel) in picture.pixels_mut().iter_mut().enumerate() {
            *pixel = PremultipliedColorU8::from_rgba(if i % 8 < 4 { 255 } else { 0 }, 0, if i % 8 < 4 { 0 } else { 255 }, 255).unwrap();
        }
        ui.set_picture("p", Some(picture));
        ui.repaint_all();
        let frame = ui.frame().unwrap().0;
        for (x, y) in [(1, 1), (18, 18)] {
            assert_eq!(frame.pixel(x, y).map(|p| (p.red(), p.blue())), Some((0, 255)));
        }
        assert!(ui.set("i", "part", "1 0 2 1 2").is_err());
    }

    #[test]
    fn grid_and_scroll() {
        let mut ui = ui(r#"<scroll><grid id="g" cell="80" gap="10"><stack id="a" height="70"/><stack id="b" height="70"/><stack id="c" height="70"/></grid></scroll>"#);
        assert_eq!(rect(&ui, "b").0, 200.0 / 2.0 + 5.0);
        assert_eq!(rect(&ui, "c").1, 80.0);
        // The mouse only sees the elements that are drawn.
        ui.set("a", "background", "#ffffff").unwrap();
        ui.mouse_moved(Some((5.0, 5.0)));
        ui.frame();
        ui.wheel(-1.0);
        while ui.tick(0.05, true).is_some() {
            ui.frame();
        }
        assert_eq!(rect(&ui, "c").1, 80.0 - 50.0);
    }

    #[test]
    fn a_window_stops_the_clicks() {
        let mut ui = ui(r#"<stack><button id="under" /><stack id="veil" click="true"><stack id="box" block="true" place="center center" width="50" height="50"/></stack></stack>"#);
        assert_eq!(click(&mut ui, 5.0, 5.0).as_deref(), Some("veil"));
        assert_eq!(click(&mut ui, 100.0, 50.0), None);
        ui.set("veil", "hidden", "true").unwrap();
        ui.frame();
        assert_eq!(click(&mut ui, 100.0, 50.0).as_deref(), Some("under"));
        ui.set("under", "disabled", "true").unwrap();
        assert_eq!(click(&mut ui, 100.0, 50.0), None);
    }

    #[test]
    fn explains_what_is_under_the_mouse() {
        let mut ui = ui(r##"<stack background="#000000"><button id="dot" tip="Online" place="right bottom" width="10" height="10"/></stack>"##);
        let painted = |ui: &Ui| ui.frame.as_ref().unwrap().pixels().iter().filter(|pixel| pixel.red() > 0).count();
        ui.set("dot", "hover", "true").unwrap();
        ui.tick(0.05, true);
        ui.frame();
        assert_eq!(painted(&ui), 0, "not at once");
        while ui.tick(0.05, true).is_some() {
            ui.frame();
        }
        ui.frame();
        let area = ui.tip_area.unwrap();
        assert!(painted(&ui) > 100 && area.x1 <= 200 && area.y0 >= 0 && area.y1 <= 90, "{area:?}");
        assert_eq!(click(&mut ui, 195.0, 95.0).as_deref(), Some("dot"));
        ui.mouse_moved(Some((5.0, 5.0)));
        ui.frame();
        assert_eq!(painted(&ui), 0, "it goes with the mouse");
        ui.set("dot", "hover", "true").unwrap();
        ui.remove("dot").unwrap();
        ui.tick(0.5, true);
        ui.frame();
        assert_eq!(painted(&ui), 0);
    }

    #[test]
    fn templates() {
        let mut ui = ui(r#"<column id="list"><template id="item"><row height="20" click="true"><text id="name"/></row></template></column>"#);
        ui.add("list", "item", "one").unwrap();
        ui.add("list", "item", "two").unwrap();
        assert!(ui.add("list", "item", "two").is_err());
        ui.set("two/name", "text", "Deux").unwrap();
        assert_eq!(ui.value("two/name").unwrap(), "Deux");
        ui.frame();
        assert_eq!(click(&mut ui, 5.0, 25.0).as_deref(), Some("two"));
        ui.remove("one").unwrap();
        ui.frame();
        assert_eq!(click(&mut ui, 5.0, 5.0).as_deref(), Some("two"));
        ui.clear("list").unwrap();
        assert!(ui.set("two/name", "text", "").is_err());
    }

    #[test]
    fn writes_in_a_field() {
        let mut ui = ui(r#"<input id="name" max="5"/>"#);
        click(&mut ui, 5.0, 5.0);
        ui.typed("héé\nllo");
        assert_eq!(ui.value("name").unwrap(), "héé l");
        for key in [Key::Left, Key::Left, Key::Backspace, Key::Home, Key::Delete] {
            ui.key(key, false);
        }
        assert_eq!(ui.value("name").unwrap(), "é l");
        ui.key(Key::Enter, false);
        assert_eq!(ui.events.pop().map(|e| (e.kind, e.value)), Some(("submit", "é l".into())));
    }

    #[test]
    fn the_wheel_works_between_the_lines() {
        let mut ui = ui(r##"<stack drag="true"><stack background="#111111"><scroll id="list" width="100" height="50"><column gap="40"><text text="a"/><text text="b"/><text text="c"/></column></scroll></stack></stack>"##);
        ui.mouse_moved(Some((90.0, 40.0)));
        let list = *ui.path_at((90.0, 40.0)).first().unwrap();
        assert_eq!(ui.node(list).id, "list");
        ui.wheel(-1.0);
        assert!(ui.node(list).scroll.target > 0.0);
        assert!(ui.is_handle(), "the window still moves from there");
    }

    #[test]
    fn a_slider_follows_the_mouse() {
        let mut ui = ui(r#"<row><slider id="s" width="114" min="1000" max="2000" step="250"/></row>"#);
        assert_eq!(ui.value("s").unwrap(), "1000");
        ui.mouse_moved(Some((57.0, 50.0)));
        ui.mouse_pressed();
        assert_eq!(ui.events.pop().map(|e| (e.kind, e.value)), Some(("change", "1500".into())));
        ui.mouse_moved(Some((80.0, 90.0)));
        assert_eq!(ui.value("s").unwrap(), "1750");
        ui.mouse_moved(Some((500.0, 50.0)));
        ui.mouse_released();
        assert_eq!(ui.value("s").unwrap(), "2000");
        ui.mouse_moved(Some((0.0, 50.0)));
        assert_eq!(ui.value("s").unwrap(), "2000");
        ui.set("s", "disabled", "true").unwrap();
        ui.mouse_pressed();
        assert_eq!(ui.value("s").unwrap(), "2000");
    }

    #[test]
    fn selects_and_replaces() {
        let mut ui = ui(r#"<input id="name" max="6"/>"#);
        click(&mut ui, 5.0, 5.0);
        ui.typed("été");
        ui.key(Key::Left, true);
        ui.key(Key::Left, true);
        assert_eq!(ui.copied(false).as_deref(), Some("té"));
        ui.typed("a\nb");
        assert_eq!(ui.value("name").unwrap(), "éa b");
        ui.key(Key::Home, true);
        assert_eq!(ui.copied(true).as_deref(), Some("éa b"));
        assert_eq!(ui.copied(true), None);
        ui.typed("abcdefgh");
        ui.select_all();
        ui.typed("123456789");
        assert_eq!(ui.value("name").unwrap(), "123456");
        ui.select_all();
        ui.key(Key::Right, false);
        ui.key(Key::Backspace, false);
        assert_eq!(ui.value("name").unwrap(), "12345");
    }

    #[test]
    fn a_list_keeps_what_is_seen() {
        let mut ui = ui(r##"<scroll id="list" follow="end" background="#000000"><template id="item"><stack height="30"/></template></scroll>"##);
        let fill = |ui: &mut Ui, numbers: Range<i32>| {
            ui.clear("list").unwrap();
            numbers.for_each(|n| ui.add("list", "item", &format!("n{n}")).unwrap());
            ui.frame();
        };
        // The end stays visible.
        fill(&mut ui, 10..20);
        assert_eq!(rect(&ui, "n19").1, 70.0);
        ui.add("list", "item", "n20").unwrap();
        ui.frame();
        assert_eq!(rect(&ui, "n20").1, 70.0);
        // Away from the end, new elements move nothing, before or after.
        ui.mouse_moved(Some((5.0, 5.0)));
        ui.wheel(1.0);
        while ui.tick(0.05, true).is_some() {
            ui.frame();
        }
        assert_eq!(rect(&ui, "n19").1, 100.0);
        fill(&mut ui, 0..30);
        assert_eq!(rect(&ui, "n19").1, 100.0);
        assert!(ui.events.is_empty());
        ui.wheel(100.0);
        assert_eq!(ui.events.pop().map(|e| (e.kind, e.id)), Some(("top", "list".into())));
        ui.set("list", "scroll", "end").unwrap();
        ui.frame();
        assert_eq!(rect(&ui, "n29").1, 70.0);
        // Or on one of its elements, in the middle if possible.
        for (id, y) in [("n10", 35.0), ("n0", 0.0), ("n29", 70.0)] {
            ui.set("list", "scroll", id).unwrap();
            ui.frame();
            assert_eq!(rect(&ui, id).1, y);
        }
        assert!(ui.set("list", "scroll", "nobody").is_err());
    }

    #[test]
    fn a_picture_gives_its_size() {
        let mut ui = ui(r#"<column align="start"><image id="a" src="photo" max-width="50" max-height="50"/></column>"#);
        assert_eq!(rect(&ui, "a").3, 0.0);
        ui.set_picture("photo", Pixmap::new(200, 100));
        ui.frame();
        assert_eq!(rect(&ui, "a"), (0.0, 0.0, 50.0, 25.0));
    }

    #[test]
    fn scenes() {
        let mut ui = ui(r##"<stack><scene id="s" turn="true" camera="0 0 5"><group id="g"><box id="b" color="#FF0000"/></group><template id="t"><sphere position="1 0 0"/></template></scene><button id="over" width="10" height="10" place="left top"/></stack>"##);
        let red = |ui: &mut Ui| {
            ui.frame();
            ui.frame.as_ref().unwrap().pixel(100, 50).unwrap().red()
        };
        assert!(red(&mut ui) > 100);
        assert_eq!(ui.tick(0.02, true), None, "a still scene costs nothing");
        ui.set("g", "position", "9 0 0").unwrap();
        assert!(!ui.moved && ui.needs_frame());
        assert_eq!(red(&mut ui), 0);
        ui.set("g", "position", "0 0 0").unwrap();
        ui.set("b", "hidden", "true").unwrap();
        assert_eq!(red(&mut ui), 0);
        ui.set("b", "hidden", "false").unwrap();
        ui.set("b", "scale", "2").unwrap();
        assert!(ui.set("b", "scale", "a").is_err() && ui.set("s", "fov", "200").is_err());
        assert!(red(&mut ui) > 100);
        ui.add("g", "t", "ball").unwrap();
        ui.remove("b").unwrap();
        assert_eq!(red(&mut ui), 0);
        // The mouse turns the scene, but not through a button.
        ui.set("ball", "color", "#FF0000").unwrap();
        ui.mouse_moved(Some((100.0, 50.0)));
        ui.mouse_pressed();
        ui.mouse_moved(Some((100.0 + std::f32::consts::FRAC_PI_2 / 0.012, 50.0)));
        ui.mouse_released();
        assert!(red(&mut ui) > 100);
        assert_eq!(click(&mut ui, 5.0, 5.0).as_deref(), Some("over"));
        for wrong in ["<box/>", "<scene><text/></scene>", "<scene><box><scene/></box></scene>", "<scene camera=\"0\"/>", "<scene><model src=\"a.glb\"/></scene>"] {
            assert!(Ui::new().load("a.xml", &|path| (path == "a.xml").then(|| wrong.into())).is_err(), "{wrong}");
        }
    }

    #[test]
    fn mistakes_are_explained() {
        for xml in ["<nope/>", "<row gap=\"x\"/>", "<row class=\"none\"/>", "<row><text id=\"a\"/><text id=\"a\"/></row>", "<!DOCTYPE a [<!ENTITY x \"y\">]><row/>"] {
            let mut ui = Ui::new();
            assert!(ui.load("a.xml", &|_| Some(xml.into())).unwrap_err().starts_with("a.xml"), "{xml}");
        }
        assert!(Ui::new().load("a.xml", &|_| Some("<include src=\"a.xml\"/>".into())).is_err());
    }
}
