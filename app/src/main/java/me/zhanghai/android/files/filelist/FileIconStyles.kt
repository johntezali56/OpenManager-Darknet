/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.filelist

import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import me.zhanghai.android.files.R
import me.zhanghai.android.files.settings.Settings
import me.zhanghai.android.files.util.valueCompat

/**
 * The look of folder and file icons (Settings > Appearance), owner request for 3.0.0:
 * Classic (MT-like badges, the default), 3D (glossy tiles, 3D folders) and Paper (sheets with a
 * colored label). The 3D and Paper drawables are made by tools/icons/gen_icon_styles.py. Each
 * style also gives the ".." row and the toolbar's back arrow their own color.
 */
object FileIconStyles {

    const val CLASSIC = 0
    const val THREE_D = 1
    const val PAPER = 2
    const val DESKTOP = 3
    /** 3.0.8: flat Material 3 folders in matte amber, every file on one sheet with a Lucide pictogram. */
    const val MATERIAL = 4
    /** 3.0.8: as Material, the folders in the Monet accent of Android 12+ (amber before). */
    const val MATERIAL_YOU = 5
    /** 3.5.8: colored sheets with a white Lucide pictogram, two-tone blue folders (tools/icons/gen_duotone_style.py). */
    const val DUOTONE = 6

    /** Classic icon, its 3D, Paper, Desktop (3.0.4), Material, Material You (3.0.8) and Duotone (3.5.8) version. */
    private val TABLE: Array<IntArray> = arrayOf(
        intArrayOf(R.drawable.file_apk_icon, R.drawable.file3d_apk_icon, R.drawable.filepaper_apk_icon, R.drawable.filedesk_apk_icon, R.drawable.filem3_apk_icon, R.drawable.fileyou_apk_icon, R.drawable.fileduo_apk_icon),
        intArrayOf(R.drawable.file_archive_icon, R.drawable.file3d_archive_icon, R.drawable.filepaper_archive_icon, R.drawable.filedesk_archive_icon, R.drawable.filem3_archive_icon, R.drawable.fileyou_archive_icon, R.drawable.fileduo_archive_icon),
        intArrayOf(R.drawable.file_arsc_icon, R.drawable.file3d_arsc_icon, R.drawable.filepaper_arsc_icon, R.drawable.filedesk_arsc_icon, R.drawable.filem3_arsc_icon, R.drawable.fileyou_arsc_icon, R.drawable.fileduo_arsc_icon),
        intArrayOf(R.drawable.file_audio_icon, R.drawable.file3d_audio_icon, R.drawable.filepaper_audio_icon, R.drawable.filedesk_audio_icon, R.drawable.filem3_audio_icon, R.drawable.fileyou_audio_icon, R.drawable.fileduo_audio_icon),
        intArrayOf(R.drawable.file_calendar_icon, R.drawable.file3d_calendar_icon, R.drawable.filepaper_calendar_icon, R.drawable.filedesk_calendar_icon, R.drawable.filem3_calendar_icon, R.drawable.fileyou_calendar_icon, R.drawable.fileduo_calendar_icon),
        intArrayOf(R.drawable.file_certificate_icon, R.drawable.file3d_certificate_icon, R.drawable.filepaper_certificate_icon, R.drawable.filedesk_certificate_icon, R.drawable.filem3_certificate_icon, R.drawable.fileyou_certificate_icon, R.drawable.fileduo_certificate_icon),
        intArrayOf(R.drawable.file_code_icon, R.drawable.file3d_code_icon, R.drawable.filepaper_code_icon, R.drawable.filedesk_code_icon, R.drawable.filem3_code_icon, R.drawable.fileyou_code_icon, R.drawable.fileduo_code_icon),
        intArrayOf(R.drawable.file_contact_icon, R.drawable.file3d_contact_icon, R.drawable.filepaper_contact_icon, R.drawable.filedesk_contact_icon, R.drawable.filem3_contact_icon, R.drawable.fileyou_contact_icon, R.drawable.fileduo_contact_icon),
        intArrayOf(R.drawable.file_database_icon, R.drawable.file3d_database_icon, R.drawable.filepaper_database_icon, R.drawable.filedesk_database_icon, R.drawable.filem3_database_icon, R.drawable.fileyou_database_icon, R.drawable.fileduo_database_icon),
        intArrayOf(R.drawable.file_dex_icon, R.drawable.file3d_dex_icon, R.drawable.filepaper_dex_icon, R.drawable.filedesk_dex_icon, R.drawable.filem3_dex_icon, R.drawable.fileyou_dex_icon, R.drawable.fileduo_dex_icon),
        intArrayOf(R.drawable.file_directory_icon, R.drawable.file3d_directory_icon, R.drawable.filepaper_directory_icon, R.drawable.filedesk_directory_icon, R.drawable.filem3_directory_icon, R.drawable.fileyou_directory_icon, R.drawable.fileduo_directory_icon),
        intArrayOf(R.drawable.file_document_icon, R.drawable.file3d_document_icon, R.drawable.filepaper_document_icon, R.drawable.filedesk_document_icon, R.drawable.filem3_document_icon, R.drawable.fileyou_document_icon, R.drawable.fileduo_document_icon),
        intArrayOf(R.drawable.file_ebook_icon, R.drawable.file3d_ebook_icon, R.drawable.filepaper_ebook_icon, R.drawable.filedesk_ebook_icon, R.drawable.filem3_ebook_icon, R.drawable.fileyou_ebook_icon, R.drawable.fileduo_ebook_icon),
        intArrayOf(R.drawable.file_email_icon, R.drawable.file3d_email_icon, R.drawable.filepaper_email_icon, R.drawable.filedesk_email_icon, R.drawable.filem3_email_icon, R.drawable.fileyou_email_icon, R.drawable.fileduo_email_icon),
        intArrayOf(R.drawable.file_excel_icon, R.drawable.file3d_excel_icon, R.drawable.filepaper_excel_icon, R.drawable.filedesk_excel_icon, R.drawable.filem3_excel_icon, R.drawable.fileyou_excel_icon, R.drawable.fileduo_excel_icon),
        intArrayOf(R.drawable.file_font_icon, R.drawable.file3d_font_icon, R.drawable.filepaper_font_icon, R.drawable.filedesk_font_icon, R.drawable.filem3_font_icon, R.drawable.fileyou_font_icon, R.drawable.fileduo_font_icon),
        intArrayOf(R.drawable.file_generic_icon, R.drawable.file3d_generic_icon, R.drawable.filepaper_generic_icon, R.drawable.filedesk_generic_icon, R.drawable.filem3_generic_icon, R.drawable.fileyou_generic_icon, R.drawable.fileduo_generic_icon),
        intArrayOf(R.drawable.file_image_icon, R.drawable.file3d_image_icon, R.drawable.filepaper_image_icon, R.drawable.filedesk_image_icon, R.drawable.filem3_image_icon, R.drawable.fileyou_image_icon, R.drawable.fileduo_image_icon),
        intArrayOf(R.drawable.file_parent_directory_icon, R.drawable.file3d_parent_directory_icon, R.drawable.filepaper_parent_directory_icon, R.drawable.filedesk_parent_directory_icon, R.drawable.filem3_parent_directory_icon, R.drawable.fileyou_parent_directory_icon, R.drawable.fileduo_parent_directory_icon),
        intArrayOf(R.drawable.file_pdf_icon, R.drawable.file3d_pdf_icon, R.drawable.filepaper_pdf_icon, R.drawable.filedesk_pdf_icon, R.drawable.filem3_pdf_icon, R.drawable.fileyou_pdf_icon, R.drawable.fileduo_pdf_icon),
        intArrayOf(R.drawable.file_powerpoint_icon, R.drawable.file3d_powerpoint_icon, R.drawable.filepaper_powerpoint_icon, R.drawable.filedesk_powerpoint_icon, R.drawable.filem3_powerpoint_icon, R.drawable.fileyou_powerpoint_icon, R.drawable.fileduo_powerpoint_icon),
        intArrayOf(R.drawable.file_presentation_icon, R.drawable.file3d_presentation_icon, R.drawable.filepaper_presentation_icon, R.drawable.filedesk_presentation_icon, R.drawable.filem3_presentation_icon, R.drawable.fileyou_presentation_icon, R.drawable.fileduo_presentation_icon),
        intArrayOf(R.drawable.file_sh_icon, R.drawable.file3d_sh_icon, R.drawable.filepaper_sh_icon, R.drawable.filedesk_sh_icon, R.drawable.filem3_sh_icon, R.drawable.fileyou_sh_icon, R.drawable.fileduo_sh_icon),
        intArrayOf(R.drawable.file_so_icon, R.drawable.file3d_so_icon, R.drawable.filepaper_so_icon, R.drawable.filedesk_so_icon, R.drawable.filem3_so_icon, R.drawable.fileyou_so_icon, R.drawable.fileduo_so_icon),
        intArrayOf(R.drawable.file_spreadsheet_icon, R.drawable.file3d_spreadsheet_icon, R.drawable.filepaper_spreadsheet_icon, R.drawable.filedesk_spreadsheet_icon, R.drawable.filem3_spreadsheet_icon, R.drawable.fileyou_spreadsheet_icon, R.drawable.fileduo_spreadsheet_icon),
        intArrayOf(R.drawable.file_text_icon, R.drawable.file3d_text_icon, R.drawable.filepaper_text_icon, R.drawable.filedesk_text_icon, R.drawable.filem3_text_icon, R.drawable.fileyou_text_icon, R.drawable.fileduo_text_icon),
        intArrayOf(R.drawable.file_video_icon, R.drawable.file3d_video_icon, R.drawable.filepaper_video_icon, R.drawable.filedesk_video_icon, R.drawable.filem3_video_icon, R.drawable.fileyou_video_icon, R.drawable.fileduo_video_icon),
        intArrayOf(R.drawable.file_word_icon, R.drawable.file3d_word_icon, R.drawable.filepaper_word_icon, R.drawable.filedesk_word_icon, R.drawable.filem3_word_icon, R.drawable.fileyou_word_icon, R.drawable.fileduo_word_icon),
        intArrayOf(R.drawable.file_xml_mt_icon, R.drawable.file3d_xml_mt_icon, R.drawable.filepaper_xml_mt_icon, R.drawable.filedesk_xml_mt_icon, R.drawable.filem3_xml_mt_icon, R.drawable.fileyou_xml_mt_icon, R.drawable.fileduo_xml_mt_icon),
        intArrayOf(R.drawable.ic_exec_elf_generic, R.drawable.file3d_elf_icon, R.drawable.filepaper_elf_icon, R.drawable.filedesk_elf_icon, R.drawable.filem3_elf_icon, R.drawable.fileyou_elf_icon, R.drawable.fileduo_elf_icon),
        intArrayOf(R.drawable.file_directory_thumbnail, R.drawable.file3d_directory_icon, R.drawable.filepaper_directory_icon, R.drawable.filedesk_directory_icon, R.drawable.filem3_directory_icon, R.drawable.fileyou_directory_icon, R.drawable.fileduo_directory_icon),
    )

    private val BY_CLASSIC: Map<Int, IntArray> = HashMap<Int, IntArray>(TABLE.size * 2).apply {
        for (row in TABLE) put(row[0], row)
    }

    @Volatile
    private var cached = -1

    /** The chosen style; read once from the settings, then kept by [update]. */
    val current: Int
        get() {
            val value = cached
            if (value >= 0) return value
            return parse(Settings.FILE_ICON_STYLE.valueCompat).also { cached = it }
        }

    fun parse(value: String?): Int = value?.toIntOrNull()?.takeIf { it in CLASSIC..DUOTONE } ?: CLASSIC

    /** Keeps the new choice; true when it changed (the lists then redraw their icons). */
    fun update(value: String?): Boolean {
        val style = parse(value)
        if (style == cached) return false
        cached = style
        return true
    }

    /** [classic] as drawn in [style]; a drawable the styles do not cover stays as it is. */
    @DrawableRes
    fun styled(@DrawableRes classic: Int, style: Int = current): Int {
        if (style == CLASSIC) return classic
        val row = BY_CLASSIC[classic] ?: return classic
        return row[style]
    }

    /** Extension-specific Duotone drawables for richer file-type variety beyond the 30 base icons. */
    private val DUOTONE_EXTENSIONS: Map<String, Int> = HashMap<String, Int>(64).apply {
        fun mapAll(resId: Int, vararg exts: String) {
            for (ext in exts) put(ext, resId)
        }
        mapAll(R.drawable.fileduo_json_icon, "json", "json5", "jsonl")
        mapAll(R.drawable.fileduo_html_icon, "html", "htm", "xhtml", "mhtml")
        mapAll(R.drawable.fileduo_css_icon, "css", "scss", "less")
        mapAll(R.drawable.fileduo_js_icon, "js", "mjs", "cjs", "ts", "tsx", "jsx")
        mapAll(R.drawable.fileduo_py_icon, "py", "pyw")
        mapAll(R.drawable.fileduo_kt_icon, "kt", "kts")
        mapAll(R.drawable.fileduo_java_icon, "java", "jar", "class")
        mapAll(R.drawable.fileduo_cpp_icon, "c", "cpp", "cc", "cxx", "h", "hpp", "go")
        mapAll(R.drawable.fileduo_rust_icon, "rs")
        mapAll(R.drawable.fileduo_smali_icon, "smali", "jasm")
        mapAll(R.drawable.fileduo_md_icon, "md", "markdown", "rst")
        mapAll(R.drawable.fileduo_config_icon, "ini", "conf", "cfg", "prop", "properties", "toml", "yaml", "yml", "env")
        mapAll(R.drawable.fileduo_log_icon, "log", "trace", "crash")
        mapAll(R.drawable.fileduo_exe_icon, "exe", "dll", "msi", "sys", "bat", "cmd")
        mapAll(R.drawable.fileduo_iso_icon, "iso", "img", "bin", "rom", "raw", "vhd")
        mapAll(R.drawable.fileduo_sql_icon, "sql")
        mapAll(R.drawable.fileduo_svg_icon, "svg", "psd", "ai", "eps")
        mapAll(R.drawable.fileduo_key_icon, "key", "pub", "ppk", "gpg", "asc", "jks", "keystore")
        mapAll(R.drawable.fileduo_dict_icon, "mdx", "mdd")
        mapAll(R.drawable.fileduo_backup_icon, "bak", "backup", "old", "tmp", "ab")
        mapAll(R.drawable.fileduo_7z_icon, "7z")
        mapAll(R.drawable.fileduo_rar_icon, "rar")
        mapAll(R.drawable.fileduo_tar_icon, "tar", "gz", "tgz", "bz2", "xz", "zst")
    }

    @DrawableRes
    fun duotoneExtensionIcon(extension: String): Int? =
        DUOTONE_EXTENSIONS[extension.lowercase(java.util.Locale.ROOT)]

    @DrawableRes
    fun duotoneFolderIcon(folderName: String): Int = when (folderName.lowercase(java.util.Locale.ROOT)) {
        "download", "downloads" -> R.drawable.fileduo_folder_download_icon
        "music", "audiobooks", "ringtones", "alarms", "notifications", "podcasts" -> R.drawable.fileduo_folder_music_icon
        "movies", "videos" -> R.drawable.fileduo_folder_video_icon
        "pictures", "dcim", "screenshots" -> R.drawable.fileduo_folder_image_icon
        "documents" -> R.drawable.fileduo_folder_document_icon
        "android" -> R.drawable.fileduo_folder_android_icon
        else -> R.drawable.fileduo_directory_icon
    }

    /** Every classic icon the styles redraw (tests). */
    val classicIcons: List<Int> get() = TABLE.map { it[0] }
}
