//! 3D models: scenery made of blocks, or glTF files in one piece (.glb), as exported by Blender or Blockbench. Without animation.

use crate::blocks;
use crate::image::decode;
use crate::scene::{Mesh, Part, Texture, Vertex};
use crate::style::Color;
use glam::{Mat4, Quat, Vec3};
use serde_json::Value;
use std::collections::HashMap;
use std::rc::Rc;

/// Refuse the files made to fill the memory.
const MAX_VERTICES: usize = 4_000_000;
const MAX_PARTS: usize = 10_000;
const MAX_DEPTH: usize = 64;
const MAX_TEXTURE: u32 = 4096;

/// A part of a model. Its picture can be one of those of the interface.
pub struct Piece {
    pub part: Part,
    pub picture: Option<String>,
}

/// Any kind of model.
pub fn read(data: &[u8]) -> Result<Vec<Piece>, String> {
    if data.starts_with(b"glTF") {
        return Ok(parse(data)?.into_iter().map(|part| Piece { part, picture: None }).collect());
    }
    blocks::parse(data)
}

struct File<'a> {
    json: Value,
    binary: &'a [u8],
    textures: HashMap<usize, Rc<Texture>>,
    meshes: HashMap<usize, Vec<Part>>,
    vertices: usize,
}

fn index(value: &Value) -> Option<usize> {
    value.as_u64().map(|index| index as usize)
}

fn floats<const N: usize>(value: &Value) -> Option<[f32; N]> {
    let list: Vec<f32> = value.as_array()?.iter().map(|n| n.as_f64().map(|n| n as f32)).collect::<Option<_>>()?;
    list.try_into().ok()
}

fn parse(data: &[u8]) -> Result<Vec<Part>, String> {
    let word = |at: usize| data.get(at..at + 4).map(|b| u32::from_le_bytes([b[0], b[1], b[2], b[3]]) as usize);
    if data.get(..4) != Some(b"glTF") || word(4) != Some(2) {
        return Err("not a glTF 2 file (.glb)".into());
    }
    let size = word(12).ok_or("incomplete file")?;
    let json = data.get(20..).and_then(|rest| rest.get(..size)).ok_or("incomplete file")?;
    let json = serde_json::from_slice(json).map_err(|e| e.to_string())?;
    // The second part does not exist without geometry.
    let start = 20 + size;
    let binary = match word(start) {
        Some(size) => data[start..].get(8..).and_then(|rest| rest.get(..size)).ok_or("incomplete file")?,
        None => &[],
    };
    let mut file = File { json, binary, textures: HashMap::new(), meshes: HashMap::new(), vertices: 0 };
    if let Some(needed) = file.json["extensionsRequired"].as_array().and_then(|list| list.first()) {
        return Err(format!("the model needs {needed}, which is not supported"));
    }
    let mut parts = vec![];
    let scene = index(&file.json["scene"]).unwrap_or(0);
    for node in file.json["scenes"][scene]["nodes"].as_array().cloned().unwrap_or_default() {
        file.node(index(&node).ok_or("invalid node")?, Mat4::IDENTITY, 0, &mut parts)?;
    }
    if parts.is_empty() {
        return Err("empty model".into());
    }
    Ok(parts)
}

impl File<'_> {
    fn node(&mut self, number: usize, parent: Mat4, depth: usize, parts: &mut Vec<Part>) -> Result<(), String> {
        if depth > MAX_DEPTH || parts.len() > MAX_PARTS {
            return Err("too many elements in the model".into());
        }
        let node = &self.json["nodes"][number];
        let own = match floats::<16>(&node["matrix"]) {
            Some(matrix) => Mat4::from_cols_array(&matrix),
            None => Mat4::from_scale_rotation_translation(
                floats(&node["scale"]).map_or(Vec3::ONE, Vec3::from_array),
                floats(&node["rotation"]).map_or(Quat::IDENTITY, |r| Quat::from_array(r).normalize()),
                floats(&node["translation"]).map_or(Vec3::ZERO, Vec3::from_array),
            ),
        };
        let transform = parent * own;
        let children = node["children"].as_array().cloned().unwrap_or_default();
        if let Some(mesh) = index(&node["mesh"]) {
            if !self.meshes.contains_key(&mesh) {
                let read = self.mesh(mesh)?;
                self.meshes.insert(mesh, read);
            }
            parts.extend(self.meshes[&mesh].iter().map(|part| Part { transform, ..part.clone() }));
        }
        for child in children {
            self.node(index(&child).ok_or("invalid node")?, transform, depth + 1, parts)?;
        }
        Ok(())
    }

    fn mesh(&mut self, number: usize) -> Result<Vec<Part>, String> {
        let pieces = self.json["meshes"][number]["primitives"].as_array().cloned().ok_or("invalid mesh")?;
        pieces.iter().map(|piece| self.part(piece)).collect()
    }

    fn part(&mut self, piece: &Value) -> Result<Part, String> {
        if index(&piece["mode"]).unwrap_or(4) != 4 {
            return Err("the model is not only made of triangles".into());
        }
        let attribute = |name: &str| index(&piece["attributes"][name]);
        let positions = self.numbers::<3>(attribute("POSITION").ok_or("mesh without position")?)?;
        let normals = attribute("NORMAL").map(|accessor| self.numbers::<3>(accessor)).transpose()?;
        let places = attribute("TEXCOORD_0").map(|accessor| self.numbers::<2>(accessor)).transpose()?;
        let mut indices: Vec<u32> = match index(&piece["indices"]) {
            Some(accessor) => self.numbers::<1>(accessor)?.into_iter().map(|[index]| index as u32).collect(),
            None => (0..positions.len() as u32).collect(),
        };
        indices.truncate(indices.len() / 3 * 3);
        if indices.iter().any(|index| *index as usize >= positions.len()) {
            return Err("invalid triangle".into());
        }
        let mut vertices: Vec<Vertex> = positions.iter().enumerate().map(|(i, position)| Vertex {
            position: *position,
            normal: normals.as_ref().and_then(|normals| normals.get(i)).copied().unwrap_or_default(),
            uv: places.as_ref().and_then(|places| places.get(i)).copied().unwrap_or_default(),
            shade: 1.0,
        }).collect();
        if normals.is_none() {
            // Flat triangles: they cannot share their corners.
            vertices = indices.iter().map(|index| vertices[*index as usize]).collect();
            indices = (0..vertices.len() as u32).collect();
            for corners in vertices.chunks_exact_mut(3) {
                let [a, b, c] = [0, 1, 2].map(|i| Vec3::from(corners[i].position));
                let normal = (b - a).cross(c - a).normalize_or_zero().to_array();
                corners.iter_mut().for_each(|corner| corner.normal = normal);
            }
        }
        self.vertices += vertices.len() + indices.len();
        if self.vertices > MAX_VERTICES {
            return Err("model too big".into());
        }

        let material = index(&piece["material"]).map(|number| self.json["materials"][number].clone()).unwrap_or_default();
        let base = &material["pbrMetallicRoughness"];
        let [r, g, b, a] = floats::<4>(&base["baseColorFactor"]).unwrap_or([1.0; 4]);
        // The colors of the file are linear, those of the interface are not.
        let [r, g, b] = [r, g, b].map(|part| part.clamp(0.0, 1.0).powf(1.0 / 2.2));
        let mut part = Part { mesh: Rc::new(Mesh { vertices, indices }), texture: None, color: Color { r, g, b, a }, pixelated: false, transform: Mat4::IDENTITY };
        if let Some(number) = index(&base["baseColorTexture"]["index"]) {
            let texture = self.json["textures"][number].clone();
            const NEAREST: usize = 9728;
            part.pixelated = index(&texture["sampler"]).is_some_and(|sampler| index(&self.json["samplers"][sampler]["magFilter"]) == Some(NEAREST));
            part.texture = Some(self.texture(index(&texture["source"]).ok_or("texture without picture")?)?);
        }
        Ok(part)
    }

    fn texture(&mut self, image: usize) -> Result<Rc<Texture>, String> {
        if let Some(texture) = self.textures.get(&image) {
            return Ok(texture.clone());
        }
        let view = index(&self.json["images"][image]["bufferView"]).ok_or("the pictures of the model must be inside its file")?;
        let texture = Rc::new(Texture::new(Rc::new(decode(self.view(view)?.0, MAX_TEXTURE)?)));
        self.textures.insert(image, texture.clone());
        Ok(texture)
    }

    /// A part of the binary data, and the distance between two of its elements if it is not the usual one.
    fn view(&self, number: usize) -> Result<(&[u8], Option<usize>), String> {
        let view = &self.json["bufferViews"][number];
        let start = index(&view["byteOffset"]).unwrap_or(0);
        let bytes = index(&view["byteLength"]).and_then(|size| self.binary.get(start..)?.get(..size));
        Ok((bytes.ok_or("incomplete model")?, index(&view["byteStride"])))
    }

    fn numbers<const N: usize>(&self, accessor: usize) -> Result<Vec<[f32; N]>, String> {
        let accessor = &self.json["accessors"][accessor];
        let wanted = ["", "SCALAR", "VEC2", "VEC3"][N];
        if accessor["type"] != wanted || accessor.get("sparse").is_some() {
            return Err("unsupported data in the model".into());
        }
        let (view, stride) = self.view(index(&accessor["bufferView"]).ok_or("incomplete model")?)?;
        let (kind, normalized) = (index(&accessor["componentType"]).unwrap_or(0), accessor["normalized"] == true);
        let size = match kind {
            5121 => 1,
            5123 => 2,
            5125 | 5126 => 4,
            _ => return Err("unsupported numbers in the model".into()),
        };
        let bytes = view.get(index(&accessor["byteOffset"]).unwrap_or(0)..).ok_or("incomplete model")?;
        let (count, stride) = (index(&accessor["count"]).unwrap_or(0), stride.unwrap_or(size * N));
        if count > MAX_VERTICES {
            return Err("model too big".into());
        }
        let mut list = Vec::new();
        for i in 0..count {
            let element = i.checked_mul(stride).and_then(|start| bytes.get(start..)?.get(..size * N)).ok_or("incomplete model")?;
            let mut numbers = [0.0; N];
            for (number, b) in numbers.iter_mut().zip(element.chunks_exact(size)) {
                *number = match kind {
                    5121 => b[0] as f32 / if normalized { 255.0 } else { 1.0 },
                    5123 => u16::from_le_bytes([b[0], b[1]]) as f32 / if normalized { 65535.0 } else { 1.0 },
                    // Exact: there are less vertices than a float can count.
                    5125 => u32::from_le_bytes([b[0], b[1], b[2], b[3]]) as f32,
                    _ => f32::from_le_bytes([b[0], b[1], b[2], b[3]]),
                };
                if !number.is_finite() {
                    return Err("invalid number in the model".into());
                }
            }
            list.push(numbers);
        }
        Ok(list)
    }
}

#[cfg(test)]
pub mod tests {
    use super::*;

    /// A red triangle, moved to the right by its node. Its normals are missing.
    pub fn triangle(change: impl Fn(&mut Value)) -> Vec<u8> {
        let mut binary: Vec<u8> = [[0.0f32, 0.0, 0.0], [1.0, 0.0, 0.0], [0.0, 1.0, 0.0]].concat().iter().flat_map(|n| n.to_le_bytes()).collect();
        binary.extend([0u8, 1, 2, 0]);
        let mut json = serde_json::json!({
            "asset": {"version": "2.0"}, "scene": 0, "scenes": [{"nodes": [0]}],
            "nodes": [{"translation": [2, 0, 0], "children": [1]}, {"mesh": 0}],
            "meshes": [{"primitives": [{"attributes": {"POSITION": 0}, "indices": 1, "material": 0}]}],
            "materials": [{"pbrMetallicRoughness": {"baseColorFactor": [1, 0, 0, 1]}}],
            "accessors": [{"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3"},
                          {"bufferView": 1, "componentType": 5121, "count": 3, "type": "SCALAR"}],
            "bufferViews": [{"buffer": 0, "byteLength": 36}, {"buffer": 0, "byteOffset": 36, "byteLength": 3}],
        });
        change(&mut json);
        let mut json = json.to_string().into_bytes();
        json.resize(json.len().next_multiple_of(4), b' ');
        let mut file = b"glTF\x02\0\0\0".to_vec();
        let word = |n: usize| (n as u32).to_le_bytes();
        file.extend(word(28 + json.len() + binary.len()));
        file.extend([&word(json.len())[..], b"JSON", &json, &word(binary.len()), b"BIN\0", &binary].concat());
        file
    }

    #[test]
    fn reads_a_model() {
        let parts = parse(&triangle(|_| {})).unwrap();
        assert_eq!(parts.len(), 1);
        assert_eq!(parts[0].transform.w_axis.x, 2.0);
        assert_eq!(parts[0].mesh.vertices[1].normal, [0.0, 0.0, 1.0]);
        assert_eq!((parts[0].color.r, parts[0].color.g), (1.0, 0.0));
    }

    #[test]
    fn refuses_broken_models() {
        let good = triangle(|_| {});
        for size in 0..good.len() {
            assert!(parse(&good[..size]).is_err(), "{size}");
        }
        let changes: [&dyn Fn(&mut Value); 7] = [
            &|json| json["nodes"][1]["children"] = serde_json::json!([0]),
            &|json| json["accessors"][0]["count"] = 2.into(),
            &|json| json["accessors"][0]["count"] = 4.into(),
            &|json| json["accessors"][0]["byteOffset"] = u64::MAX.into(),
            &|json| json["bufferViews"][0]["byteLength"] = u64::MAX.into(),
            &|json| json["scenes"][0]["nodes"] = serde_json::json!([9]),
            &|json| json["extensionsRequired"] = serde_json::json!(["KHR_draco_mesh_compression"]),
        ];
        for (i, change) in changes.iter().enumerate() {
            assert!(parse(&triangle(change)).is_err(), "{i}");
        }
    }
}
