#![forbid(unsafe_code)]

//! Pure-Rust, bounds-checked Android Binary XML (AXML) decoder with optional `ID2Name`
//! resource reference resolution via [`crate::arsc::ArscNameMap`].

use crate::arsc::{parse_string_pool, u16_le, u32_le, ArscNameMap, RES_STRING_POOL_TYPE};
use std::collections::{HashMap, HashSet};
use std::fmt::Write as _;
use std::sync::OnceLock;

const AXML_TYPE: u16 = 0x0003;
const CHUNK_RESOURCE_MAP: u16 = 0x0180;
const CHUNK_START_NAMESPACE: u16 = 0x0100;
const CHUNK_END_NAMESPACE: u16 = 0x0101;
const CHUNK_START_ELEMENT: u16 = 0x0102;
const CHUNK_END_ELEMENT: u16 = 0x0103;
const CHUNK_CDATA: u16 = 0x0104;

// TypedValue types
const TYPE_REFERENCE: u8 = 0x01;
const TYPE_ATTRIBUTE: u8 = 0x02;
const TYPE_STRING: u8 = 0x03;
const TYPE_FLOAT: u8 = 0x04;
const TYPE_DIMENSION: u8 = 0x05;
const TYPE_FRACTION: u8 = 0x06;
const TYPE_INT_DEC: u8 = 0x10;
const TYPE_INT_HEX: u8 = 0x11;
const TYPE_INT_BOOLEAN: u8 = 0x12;
const TYPE_INT_COLOR_ARGB8: u8 = 0x1c;
const TYPE_INT_COLOR_RGB8: u8 = 0x1d;
const TYPE_INT_COLOR_ARGB4: u8 = 0x1e;
const TYPE_INT_COLOR_RGB4: u8 = 0x1f;

const ANDROID_NS: &str = "http://schemas.android.com/apk/res/android";
const MAX_XML_DEPTH: usize = 512;
const MAX_ATTRS_PER_ELEMENT: usize = 4096;

const RADIX_MULTS: [f32; 4] = [
    1.0,
    1.0 / 128.0,
    1.0 / 32768.0,
    1.0 / 8388608.0,
];

const FRAMEWORK_ATTRS_RAW: &str =
    include_str!("../../../app/src/main/resources/me/zhanghai/android/files/file/android_attrs.txt");

fn framework_attrs() -> &'static HashMap<u32, &'static str> {
    static ATTRS: OnceLock<HashMap<u32, &'static str>> = OnceLock::new();
    ATTRS.get_or_init(|| {
        let mut map = HashMap::with_capacity(2048);
        for line in FRAMEWORK_ATTRS_RAW.lines() {
            let Some((hex, name)) = line.split_once(' ') else {
                continue;
            };
            if let Ok(id) = u32::from_str_radix(hex.trim(), 16) {
                let trimmed = name.trim();
                if !trimmed.is_empty() {
                    map.insert(id, trimmed);
                }
            }
        }
        map
    })
}

pub fn is_axml(bytes: &[u8]) -> bool {
    bytes.len() >= 8 && bytes[..4] == [0x03, 0x00, 0x08, 0x00]
}

pub fn decode(bytes: &[u8], arsc: Option<&[u8]>, id2_name: bool) -> Option<String> {
    if bytes.len() < 8 {
        return None;
    }
    if u16_le(bytes, 0)? != AXML_TYPE {
        return None;
    }
    let header_size = u16_le(bytes, 2)? as usize;
    if header_size != 8 || header_size > bytes.len() {
        return None;
    }
    let declared = u32_le(bytes, 4)? as usize;
    let doc_end = if declared >= header_size && declared <= bytes.len() {
        declared
    } else {
        bytes.len()
    };

    let arsc_map = if id2_name {
        arsc.and_then(ArscNameMap::parse)
    } else {
        None
    };

    let fw_attrs = framework_attrs();
    let mut string_pool: Vec<String> = Vec::new();
    let mut resource_ids: Vec<u32> = Vec::new();
    let mut namespaces: Vec<(String, String)> = Vec::new(); // preserves insertion order (uri, prefix)
    let mut out = String::from("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
    let mut indent: usize = 0;

    let mut pos = header_size;
    while pos + 8 <= doc_end {
        let chunk_type = u16_le(bytes, pos)?;
        let chunk_hdr = u16_le(bytes, pos + 2)? as usize;
        let chunk_size = u32_le(bytes, pos + 4)? as usize;
        if chunk_size < 8 || chunk_hdr < 8 || chunk_hdr > chunk_size {
            break;
        }
        let Some(chunk_end) = pos.checked_add(chunk_size) else {
            break;
        };
        if chunk_end > doc_end {
            break;
        }
        let chunk = &bytes[pos..chunk_end];

        match chunk_type {
            RES_STRING_POOL_TYPE => {
                string_pool = parse_string_pool(chunk, chunk_hdr);
            }
            CHUNK_RESOURCE_MAP => {
                let count = chunk.len().saturating_sub(chunk_hdr) / 4;
                resource_ids = Vec::with_capacity(count);
                for i in 0..count {
                    if let Some(id) = u32_le(chunk, chunk_hdr + i * 4) {
                        resource_ids.push(id);
                    }
                }
            }
            CHUNK_START_NAMESPACE => {
                let ext = chunk_hdr.max(16);
                if let (Some(prefix_idx), Some(uri_idx)) = (u32_le(chunk, ext), u32_le(chunk, ext + 4)) {
                    let prefix = pool_get(&string_pool, prefix_idx).unwrap_or("");
                    let uri = pool_get(&string_pool, uri_idx).unwrap_or("");
                    if !uri.is_empty() {
                        if let Some(existing) = namespaces.iter_mut().find(|(u, _)| u == uri) {
                            existing.1 = prefix.to_string();
                        } else {
                            namespaces.push((uri.to_string(), prefix.to_string()));
                        }
                    }
                }
            }
            CHUNK_END_NAMESPACE => {}
            CHUNK_START_ELEMENT => {
                let ext = chunk_hdr.max(16);
                if ext + 20 <= chunk.len() && indent < MAX_XML_DEPTH {
                    let name_idx = u32_le(chunk, ext + 4).unwrap_or(u32::MAX);
                    let attr_start = u16_le(chunk, ext + 8).unwrap_or(0) as usize;
                    let attr_size = u16_le(chunk, ext + 10).unwrap_or(0) as usize;
                    let attr_count = (u16_le(chunk, ext + 12).unwrap_or(0) as usize).min(MAX_ATTRS_PER_ELEMENT);

                    let tag_name = pool_get(&string_pool, name_idx)
                        .and_then(xml_name)
                        .unwrap_or("unknown");

                    push_indent(&mut out, indent);
                    out.push('<');
                    out.push_str(tag_name);

                    if indent == 0 {
                        let mut has_android_std = false;
                        for (uri, prefix) in &namespaces {
                            if !prefix.is_empty() && xml_name(prefix).is_none() {
                                continue;
                            }
                            if uri == ANDROID_NS && prefix == "android" {
                                has_android_std = true;
                            }
                            out.push_str("\n    xmlns");
                            if !prefix.is_empty() {
                                out.push(':');
                                out.push_str(prefix);
                            }
                            out.push_str("=\"");
                            push_escaped_xml(&mut out, uri);
                            out.push('"');
                        }
                        if !has_android_std {
                            out.push_str("\n    xmlns:android=\"");
                            out.push_str(ANDROID_NS);
                            out.push('"');
                        }
                    }

                    let mut seen: HashSet<String> = HashSet::with_capacity(attr_count);
                    if attr_size >= 20 {
                        for i in 0..attr_count {
                            let Some(attr_off) = ext.checked_add(attr_start).and_then(|s| s.checked_add(i * attr_size)) else {
                                break;
                            };
                            let Some(attr_end) = attr_off.checked_add(20) else {
                                break;
                            };
                            if attr_end > chunk.len() {
                                break;
                            }
                            let a_ns_idx = u32_le(chunk, attr_off).unwrap_or(u32::MAX);
                            let a_name_idx = u32_le(chunk, attr_off + 4).unwrap_or(u32::MAX);
                            let a_val_str_idx = u32_le(chunk, attr_off + 8).unwrap_or(u32::MAX);
                            let a_type_flags = u32_le(chunk, attr_off + 12).unwrap_or(0);
                            let a_data = u32_le(chunk, attr_off + 16).unwrap_or(0);

                            let res_id = if (a_name_idx as usize) < resource_ids.len() {
                                resource_ids[a_name_idx as usize]
                            } else {
                                0
                            };
                            let fw_name = if (res_id >> 24) == 0x01 {
                                fw_attrs.get(&res_id).copied()
                            } else {
                                None
                            };
                            let qualified = if let Some(name) = fw_name {
                                format!("android:{name}")
                            } else {
                                let a_ns = pool_get(&string_pool, a_ns_idx);
                                let name = pool_get(&string_pool, a_name_idx)
                                    .and_then(xml_name)
                                    .map(|s| s.to_string())
                                    .unwrap_or_else(|| {
                                        if res_id != 0 {
                                            format!("attr_0x{res_id:08x}")
                                        } else {
                                            format!("attr{i}")
                                        }
                                    });
                                let prefix = match a_ns {
                                    Some(ns) if !ns.is_empty() => namespaces
                                        .iter()
                                        .find(|(u, p)| u == ns && !p.is_empty() && xml_name(p).is_some())
                                        .map(|(_, p)| format!("{p}:"))
                                        .unwrap_or_default(),
                                    _ => String::new(),
                                };
                                format!("{prefix}{name}")
                            };

                            if !seen.insert(qualified.clone()) {
                                continue;
                            }

                            let val_type = (a_type_flags >> 24) as u8;
                            let raw_str = pool_get(&string_pool, a_val_str_idx);
                            let a_val = format_attr_value(
                                val_type,
                                a_data,
                                raw_str,
                                &string_pool,
                                arsc_map.as_ref(),
                            );

                            out.push('\n');
                            push_indent(&mut out, indent + 1);
                            out.push_str(&qualified);
                            out.push_str("=\"");
                            push_escaped_xml(&mut out, &a_val);
                            out.push('"');
                        }
                    }

                    out.push_str(">\n");
                    indent += 1;
                }
            }
            CHUNK_END_ELEMENT => {
                indent = indent.saturating_sub(1);
                let ext = chunk_hdr.max(16);
                let name_idx = u32_le(chunk, ext + 4).unwrap_or(u32::MAX);
                let tag_name = pool_get(&string_pool, name_idx)
                    .and_then(xml_name)
                    .unwrap_or("unknown");
                push_indent(&mut out, indent);
                out.push_str("</");
                out.push_str(tag_name);
                out.push_str(">\n");
            }
            CHUNK_CDATA => {
                let ext = chunk_hdr.max(16);
                let data_idx = u32_le(chunk, ext).unwrap_or(u32::MAX);
                let cdata = pool_get(&string_pool, data_idx).unwrap_or("");
                push_indent(&mut out, indent);
                push_escaped_xml(&mut out, cdata);
                out.push('\n');
            }
            _ => {}
        }

        pos = chunk_end;
    }

    Some(out)
}

#[inline]
fn pool_get(pool: &[String], idx: u32) -> Option<&str> {
    if idx == u32::MAX {
        return None;
    }
    pool.get(idx as usize).map(|s| s.as_str())
}

fn xml_name(s: &str) -> Option<&str> {
    if s.is_empty() || s.len() > 512 {
        return None;
    }
    let mut parts = s.split(':');
    let first = parts.next()?;
    let second = parts.next();
    if parts.next().is_some() {
        return None;
    }
    let ok_seg = |seg: &str| {
        let mut ch = seg.chars();
        let Some(c0) = ch.next() else {
            return false;
        };
        (c0.is_ascii_alphabetic() || c0 == '_')
            && ch.all(|c| c.is_ascii_alphanumeric() || matches!(c, '.' | '_' | '-'))
    };
    if ok_seg(first) && second.is_none_or(ok_seg) {
        Some(s)
    } else {
        None
    }
}

fn complex_to_float(complex: i32) -> f32 {
    let mantissa = (complex >> 8) as f32;
    let radix = ((complex >> 4) & 0x3) as usize;
    mantissa * RADIX_MULTS[radix]
}

fn format_clean_float(v: f32) -> String {
    if v.is_nan() || v.is_infinite() {
        return v.to_string();
    }
    let s = format!("{v}");
    if let Some(stripped) = s.strip_suffix(".0") {
        return stripped.to_string();
    }
    s
}

fn format_attr_value(
    val_type: u8,
    data: u32,
    raw_string: Option<&str>,
    string_pool: &[String],
    arsc: Option<&ArscNameMap>,
) -> String {
    if let Some(raw) = raw_string {
        if !raw.is_empty() {
            return raw.to_string();
        }
    }
    match val_type {
        TYPE_STRING => pool_get(string_pool, data).unwrap_or("").to_string(),
        TYPE_ATTRIBUTE => {
            if let Some(name) = arsc.and_then(|m| m.resolve(data)) {
                format!("?{name}")
            } else {
                format!("?0x{data:08X}")
            }
        }
        TYPE_REFERENCE => {
            if data == 0 {
                "@null".to_string()
            } else if let Some(name) = arsc.and_then(|m| m.resolve(data)) {
                format!("@{name}")
            } else {
                format!("@0x{data:08X}")
            }
        }
        TYPE_FLOAT => format_clean_float(f32::from_bits(data)),
        TYPE_INT_HEX => format!("0x{data:08X}"),
        TYPE_INT_BOOLEAN => if data != 0 { "true" } else { "false" }.to_string(),
        TYPE_DIMENSION => {
            let v = complex_to_float(data as i32);
            let unit = match data & 0x0F {
                0 => "px",
                1 => "dp",
                2 => "sp",
                3 => "pt",
                4 => "in",
                5 => "mm",
                _ => "",
            };
            format!("{}{}", format_clean_float(v), unit)
        }
        TYPE_FRACTION => {
            let v = complex_to_float(data as i32) * 100.0;
            let unit = match data & 0x0F {
                0 => "%",
                1 => "%p",
                _ => "",
            };
            format!("{}{}", format_clean_float(v), unit)
        }
        TYPE_INT_COLOR_ARGB8 | TYPE_INT_COLOR_RGB8 | TYPE_INT_COLOR_ARGB4 | TYPE_INT_COLOR_RGB4 => {
            format!("#{data:08X}")
        }
        TYPE_INT_DEC => (data as i32).to_string(),
        _ => {
            if data != 0 {
                (data as i32).to_string()
            } else {
                String::new()
            }
        }
    }
}

fn push_indent(out: &mut String, indent: usize) {
    for _ in 0..indent {
        out.push_str("    ");
    }
}

fn push_escaped_xml(out: &mut String, s: &str) {
    for c in s.chars() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            '\'' => out.push_str("&apos;"),
            c => {
                let _ = out.write_char(c);
            }
        }
    }
}
