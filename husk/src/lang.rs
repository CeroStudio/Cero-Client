//! Texts of the interface: one JSON file per language, with its name in "name".

use serde_json::Value;
use std::collections::{BTreeMap, HashMap};

/// Used for the texts that a language does not have yet.
const REFERENCE: &str = "en-us";

struct Language {
    name: String,
    texts: HashMap<String, String>,
}

#[derive(Default)]
pub struct Languages {
    all: BTreeMap<String, Language>,
    current: String,
}

fn flatten(prefix: &str, value: &Value, out: &mut HashMap<String, String>) {
    match value {
        Value::Object(entries) => {
            for (key, child) in entries {
                let path = if prefix.is_empty() { key.clone() } else { format!("{prefix}.{key}") };
                flatten(&path, child, out);
            }
        }
        Value::String(text) => {
            out.insert(prefix.to_string(), text.clone());
        }
        _ => {}
    }
}

impl Languages {
    pub fn add(&mut self, code: &str, json: &str) -> Result<(), String> {
        let value: Value = serde_json::from_str(json).map_err(|e| format!("{code}.json : {e}"))?;
        let name = value["name"].as_str().ok_or_else(|| format!("{code}.json: \"name\" is missing"))?.to_string();
        let mut texts = HashMap::new();
        flatten("", &value, &mut texts);
        self.all.insert(code.to_string(), Language { name, texts });
        Ok(())
    }

    /// Also accepts another region, or only the language: "fr" and "fr-ca" give "fr-fr".
    pub fn choose(&mut self, wanted: &str) -> &str {
        let wanted = wanted.to_lowercase().replace('_', "-");
        let short = wanted.split(['-', '.']).next().unwrap_or("").to_string();
        let found = self.all.keys().find(|code| **code == wanted);
        let found = found.or_else(|| self.all.keys().find(|code| code.split('-').next() == Some(&short)));
        self.current = found.cloned().unwrap_or_else(|| REFERENCE.to_string());
        &self.current
    }

    pub fn current(&self) -> &str {
        &self.current
    }

    pub fn list(&self) -> impl Iterator<Item = (&str, &str)> {
        self.all.iter().map(|(code, language)| (code.as_str(), language.name.as_str()))
    }

    pub fn get<'a>(&'a self, key: &'a str) -> &'a str {
        let find = |code: &str| self.all.get(code).and_then(|language| language.texts.get(key));
        find(&self.current).or_else(|| find(REFERENCE)).map_or(key, String::as_str)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn chooses_the_closest_language() {
        let mut languages = Languages::default();
        languages.add("fr-fr", r#"{"name":"Français (France)","play":{"launch":"Jouer"}}"#).unwrap();
        languages.add("en-us", r#"{"name":"English (US)","play":{"launch":"Play","new":"New"}}"#).unwrap();
        assert_eq!(languages.choose("fr_CA.UTF-8"), "fr-fr");
        assert_eq!(languages.get("play.launch"), "Jouer");
        assert_eq!(languages.get("play.new"), "New");
        assert_eq!(languages.get("play.none"), "play.none");
        assert_eq!(languages.choose("ja"), "en-us");
        assert!(languages.add("xx", "{}").is_err());
    }
}
