use omextract::arsc::{
    ArscNameMap, RES_STRING_POOL_TYPE, RES_TABLE_PACKAGE_TYPE, RES_TABLE_TYPE, RES_TABLE_TYPE_TYPE,
};
use omextract::axml::{decode, is_axml};

fn push_u16(buf: &mut Vec<u8>, v: u16) {
    buf.extend_from_slice(&v.to_le_bytes());
}

fn push_u32(buf: &mut Vec<u8>, v: u32) {
    buf.extend_from_slice(&v.to_le_bytes());
}

fn build_string_pool(strings: &[&str], utf8: bool) -> Vec<u8> {
    let mut chunk = Vec::new();
    push_u16(&mut chunk, RES_STRING_POOL_TYPE);
    push_u16(&mut chunk, 28);
    push_u32(&mut chunk, 0); // size placeholder
    push_u32(&mut chunk, strings.len() as u32);
    push_u32(&mut chunk, 0); // styleCount
    push_u32(&mut chunk, if utf8 { 1 << 8 } else { 0 });
    push_u32(&mut chunk, 0); // stringsStart placeholder
    push_u32(&mut chunk, 0); // stylesStart

    let offsets_pos = chunk.len();
    for _ in 0..strings.len() {
        push_u32(&mut chunk, 0);
    }
    let strings_start = chunk.len();
    for s in strings {
        let rel = (chunk.len() - strings_start) as u32;
        let slot = offsets_pos + chunk_index_offset(&chunk, offsets_pos);
        let _ = slot; // filled below via offset vec
        let _ = rel;
        if utf8 {
            let utf16_len = s.encode_utf16().count();
            chunk.push((utf16_len & 0x7F) as u8);
            chunk.push((s.len() & 0x7F) as u8);
            chunk.extend_from_slice(s.as_bytes());
            chunk.push(0);
        } else {
            let units: Vec<u16> = s.encode_utf16().collect();
            push_u16(&mut chunk, units.len() as u16);
            for u in units {
                push_u16(&mut chunk, u);
            }
            push_u16(&mut chunk, 0);
        }
    }
    while chunk.len() % 4 != 0 {
        chunk.push(0);
    }
    let total = chunk.len() as u32;
    chunk[4..8].copy_from_slice(&total.to_le_bytes());
    chunk[20..24].copy_from_slice(&(strings_start as u32).to_le_bytes());

    // Recompute offsets cleanly
    let mut cursor = strings_start;
    for (i, s) in strings.iter().enumerate() {
        let rel = (cursor - strings_start) as u32;
        let slot = 28 + i * 4;
        chunk[slot..slot + 4].copy_from_slice(&rel.to_le_bytes());
        if utf8 {
            cursor += 2 + s.len() + 1;
        } else {
            cursor += 2 + s.encode_utf16().count() * 2 + 2;
        }
    }
    chunk
}

fn chunk_index_offset(_buf: &[u8], base: usize) -> usize {
    base
}

fn build_type_chunk(
    type_id: u8,
    flags: u8,
    entry_count: u32,
    offsets: &[u32],
    entries_payload: &[u8],
) -> Vec<u8> {
    let header_size = 84u16; // includes ResTable_config placeholder
    let mut chunk = Vec::new();
    push_u16(&mut chunk, RES_TABLE_TYPE_TYPE);
    push_u16(&mut chunk, header_size);
    push_u32(&mut chunk, 0); // size placeholder
    chunk.push(type_id);
    chunk.push(flags);
    push_u16(&mut chunk, 0);
    push_u32(&mut chunk, entry_count);
    push_u32(&mut chunk, 0); // entriesStart placeholder
    chunk.resize(header_size as usize, 0);

    if (flags & 0x02) != 0 {
        // FLAG_OFFSET16
        for &o in offsets {
            push_u16(&mut chunk, o as u16);
        }
        while chunk.len() % 4 != 0 {
            chunk.push(0);
        }
    } else {
        for &o in offsets {
            push_u32(&mut chunk, o);
        }
    }

    let entries_start = chunk.len() as u32;
    chunk[16..20].copy_from_slice(&entries_start.to_le_bytes());
    chunk.extend_from_slice(entries_payload);
    while chunk.len() % 4 != 0 {
        chunk.push(0);
    }
    let total = chunk.len() as u32;
    chunk[4..8].copy_from_slice(&total.to_le_bytes());
    chunk
}

fn build_package_chunk(
    pkg_id: u32,
    pkg_name: &str,
    type_id_offset: Option<u32>,
    type_pool: &[u8],
    key_pool: &[u8],
    type_chunks: &[Vec<u8>],
) -> Vec<u8> {
    let hdr_size: u16 = if type_id_offset.is_some() { 288 } else { 280 };
    let mut pkg = Vec::new();
    push_u16(&mut pkg, RES_TABLE_PACKAGE_TYPE);
    push_u16(&mut pkg, hdr_size);
    push_u32(&mut pkg, 0); // size
    push_u32(&mut pkg, pkg_id);

    let mut name_utf16 = [0u16; 128];
    for (i, u) in pkg_name.encode_utf16().take(127).enumerate() {
        name_utf16[i] = u;
    }
    for u in name_utf16 {
        push_u16(&mut pkg, u);
    }

    let type_strings_off = hdr_size as u32;
    let key_strings_off = type_strings_off + type_pool.len() as u32;
    push_u32(&mut pkg, type_strings_off);
    push_u32(&mut pkg, 0); // lastPublicType
    push_u32(&mut pkg, key_strings_off);
    push_u32(&mut pkg, 0); // lastPublicKey
    if let Some(off) = type_id_offset {
        push_u32(&mut pkg, off);
    }

    pkg.extend_from_slice(type_pool);
    pkg.extend_from_slice(key_pool);
    for tc in type_chunks {
        pkg.extend_from_slice(tc);
    }
    let total = pkg.len() as u32;
    pkg[4..8].copy_from_slice(&total.to_le_bytes());
    pkg
}

fn build_arsc_table(pkg_chunks: &[Vec<u8>]) -> Vec<u8> {
    let mut table = Vec::new();
    push_u16(&mut table, RES_TABLE_TYPE);
    push_u16(&mut table, 12);
    push_u32(&mut table, 0);
    push_u32(&mut table, pkg_chunks.len() as u32);
    for p in pkg_chunks {
        table.extend_from_slice(p);
    }
    let total = table.len() as u32;
    table[4..8].copy_from_slice(&total.to_le_bytes());
    table
}

fn standard_entry(key_idx: u32) -> [u8; 8] {
    let mut e = [0u8; 8];
    e[0..2].copy_from_slice(&8u16.to_le_bytes());
    e[2..4].copy_from_slice(&0u16.to_le_bytes());
    e[4..8].copy_from_slice(&key_idx.to_le_bytes());
    e
}

fn compact_entry(key_idx: u16) -> [u8; 8] {
    let mut e = [0u8; 8];
    e[0..2].copy_from_slice(&key_idx.to_le_bytes());
    e[2..4].copy_from_slice(&0x0008u16.to_le_bytes()); // ENTRY_FLAG_COMPACT
    e[4..8].copy_from_slice(&123u32.to_le_bytes());
    e
}

#[test]
fn arsc_parses_standard_sparse_offset16_compact_and_filters_duplicates() {
    let type_pool = build_string_pool(&["attr", "string", "drawable"], true);
    let key_pool = build_string_pool(&["a", "app_name", "ic_main", "ic_sparse"], false);

    // Type 2 ("string"): 3 entries: id 0 -> "a", id 1 -> "a" (collision!), id 2 -> "app_name" (unique)
    let mut string_entries = Vec::new();
    string_entries.extend_from_slice(&standard_entry(0));
    string_entries.extend_from_slice(&standard_entry(0));
    string_entries.extend_from_slice(&standard_entry(1));
    let string_type = build_type_chunk(2, 0x00, 3, &[0, 8, 16], &string_entries);

    // Type 3 ("drawable") via FLAG_OFFSET16 + ENTRY_FLAG_COMPACT
    let mut draw_entries = Vec::new();
    draw_entries.extend_from_slice(&compact_entry(2));
    // offset is measured in 4-byte units for FLAG_OFFSET16, entry index 0 at unit 0, missing index 1 = 0xFFFF
    let draw_type_16 = build_type_chunk(3, 0x02, 2, &[0, 0xFFFF], &draw_entries);

    // Sparse entry in same package at id 0x0010 -> "ic_sparse"
    let mut sparse_payload = Vec::new();
    sparse_payload.extend_from_slice(&standard_entry(3));
    let packed_sparse = (16u32) | (0u32 << 16); // eid=16, off16=0
    let draw_sparse = build_type_chunk(3, 0x01, 1, &[packed_sparse], &sparse_payload);

    let pkg = build_package_chunk(
        0x7F,
        "com.example.test",
        Some(0),
        &type_pool,
        &key_pool,
        &[string_type, draw_type_16, draw_sparse],
    );
    let arsc = build_arsc_table(&[pkg]);
    let map = ArscNameMap::parse(&arsc).expect("valid arsc");

    // Unique IDs resolve properly
    assert_eq!(map.resolve(0x7F02_0002), Some("string/app_name"));
    assert_eq!(map.resolve(0x7F03_0000), Some("drawable/ic_main"));
    assert_eq!(map.resolve(0x7F03_0010), Some("drawable/ic_sparse"));

    // Colliding obfuscated names ("string/a" for both 0x7F020000 and 0x7F020001) MUST be omitted
    assert_eq!(map.resolve(0x7F02_0000), None);
    assert_eq!(map.resolve(0x7F02_0001), None);
}

#[test]
fn arsc_honors_nonzero_type_id_offset_and_clamps_obfuscated_counts() {
    // Package uses typeIdOffset = 2; type_pool[0] is "xml" which sits at type_id = 3
    let type_pool = build_string_pool(&["xml"], true);
    let key_pool = build_string_pool(&["file_paths"], true);
    let mut payload = Vec::new();
    payload.extend_from_slice(&standard_entry(0));
    let xml_type = build_type_chunk(3, 0x00, 1, &[0], &payload);

    let pkg = build_package_chunk(
        0x7F,
        "com.example.split",
        Some(2),
        &type_pool,
        &key_pool,
        &[xml_type],
    );
    let mut arsc = build_arsc_table(&[pkg]);

    let map = ArscNameMap::parse(&arsc).expect("split arsc parses");
    assert_eq!(map.resolve(0x7F03_0000), Some("xml/file_paths"));

    // Simulate NP Manager inflated string_count inside type string pool: should not panic or OOM
    let spoof_pos = 12 + 288 + 8; // inside first ResStringPool string_count
    arsc[spoof_pos..spoof_pos + 4].copy_from_slice(&0x7FFF_FFFFu32.to_le_bytes());
    let _ = ArscNameMap::parse(&arsc);
}

fn axml_chunk(chunk_type: u16, header_size: u16, body: &[u8]) -> Vec<u8> {
    let mut c = Vec::new();
    push_u16(&mut c, chunk_type);
    push_u16(&mut c, header_size);
    push_u32(&mut c, (8 + body.len()) as u32);
    c.extend_from_slice(body);
    c
}

#[test]
fn axml_decodes_manifest_with_id2name_toggle_and_complex_values() {
    let arsc_type_pool = build_string_pool(&["attr", "string"], true);
    let arsc_key_pool = build_string_pool(&["a", "app_name"], true);
    let mut str_payload = Vec::new();
    str_payload.extend_from_slice(&standard_entry(0));
    str_payload.extend_from_slice(&standard_entry(0));
    str_payload.extend_from_slice(&standard_entry(1));
    let str_type = build_type_chunk(2, 0, 3, &[0, 8, 16], &str_payload);
    let pkg = build_package_chunk(0x7F, "com.example.app", Some(0), &arsc_type_pool, &arsc_key_pool, &[str_type]);
    let arsc = build_arsc_table(&[pkg]);

    // Strings in AXML:
    // 0: "label" (attr matching framework 0x01010001)
    // 1: "theme" (attr matching framework 0x01010000)
    // 2: "name"  (attr matching framework 0x01010003)
    // 3: "textSize" (attr matching framework 0x01010095)
    // 4: "android"
    // 5: "http://schemas.android.com/apk/res/android"
    // 6: "manifest"
    // 7: "package"
    // 8: "com.example.app"
    let sp = build_string_pool(
        &[
            "label",
            "theme",
            "name",
            "textSize",
            "android",
            "http://schemas.android.com/apk/res/android",
            "manifest",
            "package",
            "com.example.app",
        ],
        true,
    );

    let mut res_map_body = Vec::new();
    push_u32(&mut res_map_body, 0x0101_0001); // label
    push_u32(&mut res_map_body, 0x0101_0000); // theme
    push_u32(&mut res_map_body, 0x0101_0003); // name
    push_u32(&mut res_map_body, 0x0101_0095); // textSize
    let res_map = axml_chunk(0x0180, 8, &res_map_body);

    let mut ns_body = Vec::new();
    push_u32(&mut ns_body, 1); // lineNumber
    push_u32(&mut ns_body, u32::MAX); // comment
    push_u32(&mut ns_body, 4); // "android"
    push_u32(&mut ns_body, 5); // URI
    let start_ns = axml_chunk(0x0100, 16, &ns_body);

    let mut attrs = Vec::new();
    // helper to push 20-byte attribute
    let mut add_attr = |ns: u32, name: u32, val_str: u32, vtype: u8, data: u32| {
        push_u32(&mut attrs, ns);
        push_u32(&mut attrs, name);
        push_u32(&mut attrs, val_str);
        push_u32(&mut attrs, ((vtype as u32) << 24) | 0x0000_0008);
        push_u32(&mut attrs, data);
    };
    add_attr(u32::MAX, 7, 8, 0x03, 8); // package="com.example.app"
    add_attr(5, 0, u32::MAX, 0x01, 0x7F02_0002); // android:label -> unique @string/app_name
    add_attr(5, 1, u32::MAX, 0x01, 0x7F02_0000); // android:theme -> colliding @0x7f020000
    add_attr(5, 3, u32::MAX, 0x05, (14u32 << 8) | 0x02); // android:textSize="14sp"

    let mut elem_body = Vec::new();
    push_u32(&mut elem_body, 2); // lineNumber
    push_u32(&mut elem_body, u32::MAX); // comment
    push_u32(&mut elem_body, u32::MAX); // ns
    push_u32(&mut elem_body, 6); // "manifest"
    push_u16(&mut elem_body, 20); // attrStart
    push_u16(&mut elem_body, 20); // attrSize
    push_u16(&mut elem_body, 4); // attrCount
    push_u16(&mut elem_body, 0); // idIndex
    push_u16(&mut elem_body, 0); // classIndex
    push_u16(&mut elem_body, 0); // styleIndex
    elem_body.extend_from_slice(&attrs);
    let start_elem = axml_chunk(0x0102, 16, &elem_body);

    let mut end_body = Vec::new();
    push_u32(&mut end_body, 3);
    push_u32(&mut end_body, u32::MAX);
    push_u32(&mut end_body, u32::MAX);
    push_u32(&mut end_body, 6);
    let end_elem = axml_chunk(0x0103, 16, &end_body);
    let end_ns = axml_chunk(0x0101, 16, &ns_body);

    let mut axml = Vec::new();
    push_u16(&mut axml, 0x0003);
    push_u16(&mut axml, 8);
    push_u32(&mut axml, 0);
    axml.extend_from_slice(&sp);
    axml.extend_from_slice(&res_map);
    axml.extend_from_slice(&start_ns);
    axml.extend_from_slice(&start_elem);
    axml.extend_from_slice(&end_elem);
    axml.extend_from_slice(&end_ns);
    let total = axml.len() as u32;
    axml[4..8].copy_from_slice(&total.to_le_bytes());

    assert!(is_axml(&axml));
    assert!(!is_axml(&[0x3c, 0x3f, 0x78, 0x6d, 0x6c, 0x20, 0x76, 0x65]));

    let with_id2name = decode(&axml, Some(&arsc), true).expect("decode id2name=true");
    assert!(with_id2name.contains("android:label=\"@string/app_name\""), "{with_id2name}");
    assert!(with_id2name.contains("android:theme=\"@0x7F020000\""), "{with_id2name}");
    assert!(with_id2name.contains("android:textSize=\"14sp\""), "{with_id2name}");
    assert!(with_id2name.contains("package=\"com.example.app\""), "{with_id2name}");

    let raw_ids = decode(&axml, Some(&arsc), false).expect("decode id2name=false");
    assert!(raw_ids.contains("android:label=\"@0x7F020002\""), "{raw_ids}");
    assert!(raw_ids.contains("android:theme=\"@0x7F020000\""), "{raw_ids}");
}
