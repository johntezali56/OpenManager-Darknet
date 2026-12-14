#![forbid(unsafe_code)]

//! Pure-Rust, bounds-checked Android `resources.arsc` (binary resource table) name index
//! and shared `ResStringPool` decoder. Designed for untrusted / obfuscated APKs.

use std::collections::HashMap;

pub const RES_STRING_POOL_TYPE: u16 = 0x0001;
pub const RES_TABLE_TYPE: u16 = 0x0002;
pub const RES_TABLE_PACKAGE_TYPE: u16 = 0x0200;
pub const RES_TABLE_TYPE_TYPE: u16 = 0x0201;

const FLAG_SPARSE: u8 = 0x01;
const FLAG_OFFSET16: u8 = 0x02;
const ENTRY_FLAG_COMPACT: u16 = 0x0008;
const MAX_STRING_POOL_COUNT: usize = 500_000;

#[inline]
pub(crate) fn u16_le(b: &[u8], off: usize) -> Option<u16> {
    let s = b.get(off..off.checked_add(2)?)?;
    Some(u16::from_le_bytes([s[0], s[1]]))
}

#[inline]
pub(crate) fn u32_le(b: &[u8], off: usize) -> Option<u32> {
    let s = b.get(off..off.checked_add(4)?)?;
    Some(u32::from_le_bytes([s[0], s[1], s[2], s[3]]))
}

/// Decodes an Android `ResStringPool` chunk (`&bytes[chunk_pos..chunk_end]`) safely.
/// Protects against NP Manager / obfuscator-inflated counts and out-of-bounds offsets
/// by clamping to the actual offset table and string payload region.
pub(crate) fn parse_string_pool(chunk: &[u8], header_size: usize) -> Vec<String> {
    if header_size < 28 || chunk.len() < 28 || header_size > chunk.len() {
        return Vec::new();
    }
    let string_count = u32_le(chunk, 8).unwrap_or(0) as usize;
    let style_count = u32_le(chunk, 12).unwrap_or(0) as usize;
    let flags = u32_le(chunk, 16).unwrap_or(0);
    let strings_start = u32_le(chunk, 20).unwrap_or(0) as usize;
    let styles_start = u32_le(chunk, 24).unwrap_or(0) as usize;
    let is_utf8 = (flags & (1 << 8)) != 0;

    if string_count == 0 {
        return Vec::new();
    }

    let table_end = if strings_start >= header_size && strings_start <= chunk.len() {
        strings_start
    } else {
        chunk.len()
    };
    let slots = table_end.saturating_sub(header_size) / 4;
    let count = string_count.min(slots).min(MAX_STRING_POOL_COUNT);
    if count == 0 || strings_start >= chunk.len() {
        return Vec::new();
    }

    let data_end = if style_count > 0 && styles_start > strings_start && styles_start <= chunk.len() {
        styles_start
    } else {
        chunk.len()
    };

    let mut result = Vec::with_capacity(count);
    for i in 0..count {
        let Some(rel) = u32_le(chunk, header_size + i * 4) else {
            break;
        };
        let Some(pos_start) = strings_start.checked_add(rel as usize) else {
            result.push(String::new());
            continue;
        };
        if pos_start >= data_end {
            result.push(String::new());
            continue;
        }
        if is_utf8 {
            let mut pos = pos_start;
            let Some(&b_char) = chunk.get(pos) else {
                result.push(String::new());
                continue;
            };
            pos += if (b_char & 0x80) != 0 { 2 } else { 1 };
            let Some(&b0) = chunk.get(pos) else {
                result.push(String::new());
                continue;
            };
            let byte_len = if (b0 & 0x80) != 0 {
                let Some(&b1) = chunk.get(pos + 1) else {
                    result.push(String::new());
                    continue;
                };
                pos += 2;
                (((b0 & 0x7F) as usize) << 8) | (b1 as usize)
            } else {
                pos += 1;
                b0 as usize
            };
            let s = match pos.checked_add(byte_len).and_then(|end| {
                if end <= data_end {
                    chunk.get(pos..end)
                } else {
                    None
                }
            }) {
                Some(slice) => String::from_utf8_lossy(slice).into_owned(),
                None => String::new(),
            };
            result.push(s);
        } else {
            let mut pos = pos_start;
            let Some(w0) = u16_le(chunk, pos) else {
                result.push(String::new());
                continue;
            };
            let char_len = if (w0 & 0x8000) != 0 {
                let Some(w1) = u16_le(chunk, pos + 2) else {
                    result.push(String::new());
                    continue;
                };
                pos += 4;
                (((w0 & 0x7FFF) as usize) << 16) | (w1 as usize)
            } else {
                pos += 2;
                w0 as usize
            };
            let s = match char_len
                .checked_mul(2)
                .and_then(|blen| pos.checked_add(blen))
                .and_then(|end| if end <= data_end { chunk.get(pos..end) } else { None })
            {
                Some(slice) => decode_utf16_le(slice),
                None => String::new(),
            };
            result.push(s);
        }
    }
    result
}

fn decode_utf16_le(bytes: &[u8]) -> String {
    let iter = bytes
        .chunks_exact(2)
        .map(|pair| u16::from_le_bytes([pair[0], pair[1]]));
    char::decode_utf16(iter)
        .map(|r| r.unwrap_or(char::REPLACEMENT_CHARACTER))
        .collect()
}

fn decode_fixed_utf16_name(slice: &[u8]) -> String {
    let mut code_units = Vec::new();
    for pair in slice.chunks_exact(2) {
        let u = u16::from_le_bytes([pair[0], pair[1]]);
        if u == 0 {
            break;
        }
        code_units.push(u);
    }
    char::decode_utf16(code_units)
        .map(|r| r.unwrap_or(char::REPLACEMENT_CHARACTER))
        .collect()
}

/// Checks whether `name` is a clean Android resource identifier (`type` or `entry` name).
pub(crate) fn is_valid_res_segment(name: &str) -> bool {
    if name.is_empty() || name.len() > 256 {
        return false;
    }
    let mut chars = name.chars();
    let Some(first) = chars.next() else {
        return false;
    };
    if !(first.is_ascii_alphabetic() || first == '_') {
        return false;
    }
    chars.all(|c| c.is_ascii_alphanumeric() || matches!(c, '_' | '.' | '-'))
}

#[derive(Debug, Clone)]
pub struct ArscNameMap {
    names: HashMap<u32, String>,
}

impl ArscNameMap {
    /// Parses `resources.arsc` bytes safely and builds an unambiguous `res_id -> formatted_ref`
    /// map (e.g. `0x7F0A0001 -> "string/app_name"`).
    ///
    /// If an APK obfuscator assigned identical `(type, name)` to multiple distinct resource IDs,
    /// those ambiguous entries are omitted so callers preserve hex IDs and never collide on rebuild.
    pub fn parse(bytes: &[u8]) -> Option<Self> {
        if bytes.len() < 12 {
            return None;
        }
        if u16_le(bytes, 0)? != RES_TABLE_TYPE {
            return None;
        }
        let header_size = u16_le(bytes, 2)? as usize;
        if header_size < 12 || header_size > bytes.len() {
            return None;
        }
        let declared = u32_le(bytes, 4)? as usize;
        let table_end = if declared >= header_size && declared <= bytes.len() {
            declared
        } else {
            bytes.len()
        };

        let mut by_id: HashMap<u32, (u8, String, String, String)> = HashMap::new();
        let mut first_app_pkg: Option<u8> = None;

        let mut pos = header_size;
        while pos + 8 <= table_end {
            let chunk_type = u16_le(bytes, pos)?;
            let chunk_hdr = u16_le(bytes, pos + 2)? as usize;
            let chunk_size = u32_le(bytes, pos + 4)? as usize;
            if chunk_size < 8 || chunk_hdr < 8 || chunk_hdr > chunk_size {
                break;
            }
            let Some(chunk_end) = pos.checked_add(chunk_size) else {
                break;
            };
            if chunk_end > table_end {
                break;
            }
            if chunk_type == RES_TABLE_PACKAGE_TYPE {
                let pkg_chunk = &bytes[pos..chunk_end];
                if let Some((pkg_byte, entries)) = parse_package_chunk(pkg_chunk, chunk_hdr) {
                    if first_app_pkg.is_none() && pkg_byte != 0x01 {
                        first_app_pkg = Some(pkg_byte);
                    }
                    for (res_id, pkg_name, type_name, entry_name) in entries {
                        by_id
                            .entry(res_id)
                            .or_insert((pkg_byte, pkg_name, type_name, entry_name));
                    }
                }
            }
            pos = chunk_end;
        }

        if by_id.is_empty() {
            return Some(Self {
                names: HashMap::new(),
            });
        }

        // Count distinct resource IDs per (pkg_byte, type_name, entry_name) to filter collisions.
        let mut counts: HashMap<(u8, &str, &str), usize> = HashMap::with_capacity(by_id.len());
        for (pkg_byte, _, type_name, entry_name) in by_id.values() {
            *counts
                .entry((*pkg_byte, type_name.as_str(), entry_name.as_str()))
                .or_insert(0) += 1;
        }

        let primary = first_app_pkg.unwrap_or(0x7F);
        let mut names = HashMap::with_capacity(by_id.len());
        for (&res_id, (pkg_byte, pkg_name, type_name, entry_name)) in &by_id {
            if counts
                .get(&(*pkg_byte, type_name.as_str(), entry_name.as_str()))
                .copied()
                .unwrap_or(0)
                != 1
            {
                continue;
            }
            let formatted = if *pkg_byte == 0x01 {
                format!("android:{type_name}/{entry_name}")
            } else if *pkg_byte == primary || pkg_name.is_empty() || !is_valid_res_segment(pkg_name) {
                format!("{type_name}/{entry_name}")
            } else {
                format!("{pkg_name}:{type_name}/{entry_name}")
            };
            names.insert(res_id, formatted);
        }

        Some(Self { names })
    }

    pub fn resolve(&self, res_id: u32) -> Option<&str> {
        self.names.get(&res_id).map(|s| s.as_str())
    }

    pub fn len(&self) -> usize {
        self.names.len()
    }

    pub fn is_empty(&self) -> bool {
        self.names.is_empty()
    }
}

fn parse_pool_at(container: &[u8], offset: usize) -> Option<Vec<String>> {
    if offset.checked_add(8)? > container.len() {
        return None;
    }
    if u16_le(container, offset)? != RES_STRING_POOL_TYPE {
        return None;
    }
    let hdr = u16_le(container, offset + 2)? as usize;
    let size = u32_le(container, offset + 4)? as usize;
    if size < 28 || hdr < 28 || hdr > size {
        return None;
    }
    let end = offset.checked_add(size)?;
    if end > container.len() {
        return None;
    }
    Some(parse_string_pool(&container[offset..end], hdr))
}

fn parse_package_chunk(
    pkg: &[u8],
    header_size: usize,
) -> Option<(u8, Vec<(u32, String, String, String)>)> {
    if header_size < 280 || header_size > pkg.len() {
        return None;
    }
    let pkg_id_raw = u32_le(pkg, 8)?;
    let pkg_byte = (pkg_id_raw & 0xFF) as u8;
    let pkg_name = decode_fixed_utf16_name(pkg.get(12..268)?);

    let type_strings_off = u32_le(pkg, 268)? as usize;
    let key_strings_off = u32_le(pkg, 276)? as usize;
    let type_id_offset = if header_size >= 288 {
        let off = u32_le(pkg, 284)? as usize;
        if off > 255 {
            return None;
        }
        off
    } else {
        0
    };

    let mut type_pool = if type_strings_off >= header_size {
        parse_pool_at(pkg, type_strings_off)
    } else {
        None
    };
    let mut key_pool = if key_strings_off >= header_size {
        parse_pool_at(pkg, key_strings_off)
    } else {
        None
    };

    // Walk child chunks once: recover pools if header offsets were zero/invalid, and read types.
    let mut out = Vec::new();
    let mut child_pools = 0usize;
    let mut pos = header_size;
    while pos + 8 <= pkg.len() {
        let ctype = u16_le(pkg, pos)?;
        let chdr = u16_le(pkg, pos + 2)? as usize;
        let csize = u32_le(pkg, pos + 4)? as usize;
        if csize < 8 || chdr < 8 || chdr > csize {
            break;
        }
        let Some(cend) = pos.checked_add(csize) else {
            break;
        };
        if cend > pkg.len() {
            break;
        }
        let chunk = &pkg[pos..cend];
        match ctype {
            RES_STRING_POOL_TYPE => {
                if child_pools == 0 && type_pool.is_none() {
                    type_pool = Some(parse_string_pool(chunk, chdr));
                } else if child_pools == 1 && key_pool.is_none() {
                    key_pool = Some(parse_string_pool(chunk, chdr));
                }
                child_pools += 1;
            }
            RES_TABLE_TYPE_TYPE => {
                if let (Some(tp), Some(kp)) = (type_pool.as_deref(), key_pool.as_deref()) {
                    parse_type_chunk(
                        chunk,
                        chdr,
                        pkg_byte,
                        &pkg_name,
                        type_id_offset,
                        tp,
                        kp,
                        &mut out,
                    );
                }
            }
            _ => {}
        }
        pos = cend;
    }

    Some((pkg_byte, out))
}

fn parse_type_chunk(
    chunk: &[u8],
    header_size: usize,
    pkg_byte: u8,
    pkg_name: &str,
    type_id_offset: usize,
    type_pool: &[String],
    key_pool: &[String],
    out: &mut Vec<(u32, String, String, String)>,
) {
    if header_size < 20 || header_size > chunk.len() || chunk.len() < 20 {
        return;
    }
    let type_id = chunk[8];
    if type_id == 0 {
        return;
    }
    let Some(type_idx) = (type_id as usize).checked_sub(1 + type_id_offset) else {
        return;
    };
    let Some(type_name) = type_pool.get(type_idx) else {
        return;
    };
    if !is_valid_res_segment(type_name) {
        return;
    }

    let flags = chunk[9];
    let Some(entry_count_u32) = u32_le(chunk, 12) else {
        return;
    };
    let entry_count = entry_count_u32 as usize;
    let Some(entries_start_u32) = u32_le(chunk, 16) else {
        return;
    };
    let entries_start = entries_start_u32 as usize;
    if entries_start > chunk.len() {
        return;
    }

    let offsets_start = header_size;
    let offsets_end = entries_start.min(chunk.len());
    if offsets_start > offsets_end {
        return;
    }
    let avail = offsets_end - offsets_start;

    if (flags & FLAG_SPARSE) != 0 {
        let count = entry_count.min(avail / 4);
        for i in 0..count {
            let p = offsets_start + i * 4;
            let Some(eid) = u16_le(chunk, p) else { break };
            let Some(off16) = u16_le(chunk, p + 2) else { break };
            if off16 == 0xFFFF {
                continue;
            }
            let entry_off = (off16 as usize) * 4;
            extract_entry_name(
                chunk,
                entries_start,
                entry_off,
                pkg_byte,
                pkg_name,
                type_id,
                type_name,
                eid,
                key_pool,
                out,
            );
        }
    } else if (flags & FLAG_OFFSET16) != 0 {
        let count = entry_count.min(avail / 2);
        for i in 0..count {
            let p = offsets_start + i * 2;
            let Some(off16) = u16_le(chunk, p) else { break };
            if off16 == 0xFFFF {
                continue;
            }
            let entry_off = (off16 as usize) * 4;
            extract_entry_name(
                chunk,
                entries_start,
                entry_off,
                pkg_byte,
                pkg_name,
                type_id,
                type_name,
                i as u16,
                key_pool,
                out,
            );
        }
    } else {
        let count = entry_count.min(avail / 4);
        for i in 0..count {
            let p = offsets_start + i * 4;
            let Some(off32) = u32_le(chunk, p) else { break };
            if off32 == 0xFFFF_FFFF {
                continue;
            }
            let entry_off = off32 as usize;
            extract_entry_name(
                chunk,
                entries_start,
                entry_off,
                pkg_byte,
                pkg_name,
                type_id,
                type_name,
                i as u16,
                key_pool,
                out,
            );
        }
    }
}

#[allow(clippy::too_many_arguments)]
fn extract_entry_name(
    chunk: &[u8],
    entries_start: usize,
    entry_off: usize,
    pkg_byte: u8,
    pkg_name: &str,
    type_id: u8,
    type_name: &str,
    entry_id: u16,
    key_pool: &[String],
    out: &mut Vec<(u32, String, String, String)>,
) {
    let Some(entry_pos) = entries_start.checked_add(entry_off) else {
        return;
    };
    let Some(entry_end) = entry_pos.checked_add(8) else {
        return;
    };
    if entry_end > chunk.len() {
        return;
    }
    let Some(entry_flags) = u16_le(chunk, entry_pos + 2) else {
        return;
    };
    let key_idx = if (entry_flags & ENTRY_FLAG_COMPACT) != 0 {
        let Some(k) = u16_le(chunk, entry_pos) else {
            return;
        };
        k as usize
    } else {
        let Some(k) = u32_le(chunk, entry_pos + 4) else {
            return;
        };
        k as usize
    };
    let Some(entry_name) = key_pool.get(key_idx) else {
        return;
    };
    if !is_valid_res_segment(entry_name) {
        return;
    }
    let res_id = ((pkg_byte as u32) << 24) | ((type_id as u32) << 16) | (entry_id as u32);
    out.push((
        res_id,
        pkg_name.to_string(),
        type_name.to_string(),
        entry_name.clone(),
    ));
}
