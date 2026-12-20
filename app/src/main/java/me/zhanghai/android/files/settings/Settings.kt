/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * All Rights Reserved.
 */

package me.zhanghai.android.files.settings

import android.os.Environment
import android.text.TextUtils
import java8.nio.file.Path
import java8.nio.file.Paths
import me.zhanghai.android.files.R
import me.zhanghai.android.files.app.application
import me.zhanghai.android.files.compat.EnvironmentCompat2
import me.zhanghai.android.files.filelist.FileSortOptions
import me.zhanghai.android.files.filelist.FileViewType
import me.zhanghai.android.files.filelist.OpenApkDefaultAction
import me.zhanghai.android.files.navigation.BookmarkDirectory
import me.zhanghai.android.files.navigation.StandardDirectorySettings
import me.zhanghai.android.files.provider.root.RootStrategy
import me.zhanghai.android.files.storage.FileSystemRoot
import me.zhanghai.android.files.storage.PrimaryStorageVolume
import me.zhanghai.android.files.storage.Storage
import me.zhanghai.android.files.theme.custom.ThemeColor
import me.zhanghai.android.files.theme.night.NightMode
import me.zhanghai.android.files.util.valueCompat
import java.io.File

object Settings {
    val STORAGES: SettingLiveData<List<Storage>> =
        ParcelValueSettingLiveData(
            R.string.pref_key_storages,
            listOf(FileSystemRoot(null, true), PrimaryStorageVolume(null, true))
        )

    val FILE_LIST_DEFAULT_DIRECTORY: SettingLiveData<Path> =
        ParcelValueSettingLiveData(
            R.string.pref_key_file_list_default_directory,
            @Suppress("DEPRECATION")
            Paths.get(Environment.getExternalStorageDirectory().absolutePath)
        )

    val FILE_LIST_DEFAULT_DIRECTORY_RIGHT: SettingLiveData<Path> =
        ParcelValueSettingLiveData(
            R.string.pref_key_file_list_default_directory_right,
            @Suppress("DEPRECATION")
            Paths.get(Environment.getExternalStorageDirectory().absolutePath)
        )

    val FILE_LIST_PERSISTENT_DRAWER_OPEN: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_file_list_persistent_drawer_open,
            R.bool.pref_default_value_file_list_persistent_drawer_open
        )

    val FILE_LIST_SHOW_HIDDEN_FILES: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_file_list_show_hidden_files,
            R.bool.pref_default_value_file_list_show_hidden_files
        )

    val FILE_LIST_VIEW_TYPE: SettingLiveData<FileViewType> =
        EnumSettingLiveData(
            R.string.pref_key_file_list_view_type, R.string.pref_default_value_file_list_view_type,
            FileViewType::class.java
        )

    val FILE_LIST_SORT_OPTIONS: SettingLiveData<FileSortOptions> =
        ParcelValueSettingLiveData(
            R.string.pref_key_file_list_sort_options,
            FileSortOptions(FileSortOptions.By.NAME, FileSortOptions.Order.ASCENDING, true)
        )

    /** The right panel's order: each panel sorts on its own, as MT's two windows do (#18). */
    val FILE_LIST_SORT_OPTIONS_RIGHT: SettingLiveData<FileSortOptions> =
        ParcelValueSettingLiveData(
            R.string.pref_key_file_list_sort_options_right,
            FileSortOptions(FileSortOptions.By.NAME, FileSortOptions.Order.ASCENDING, true)
        )

    /** The order a panel falls back to where its folder has none of its own. */
    fun fileListSortOptions(isRightPanel: Boolean): SettingLiveData<FileSortOptions> =
        if (isRightPanel) FILE_LIST_SORT_OPTIONS_RIGHT else FILE_LIST_SORT_OPTIONS

    val CREATE_ARCHIVE_TYPE: SettingLiveData<Int> =
        ResourceIdSettingLiveData(R.string.pref_key_create_archive_type, R.id.zipRadio)

    val CREATE_ARCHIVE_LEVEL: SettingLiveData<Int> =
        IntegerSettingLiveData(
            R.string.pref_key_create_archive_level, R.integer.pref_default_value_create_archive_level
        )

    val FTP_SERVER_ANONYMOUS_LOGIN: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_ftp_server_anonymous_login,
            R.bool.pref_default_value_ftp_server_anonymous_login
        )

    val FTP_SERVER_USERNAME: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_ftp_server_username, R.string.pref_default_value_ftp_server_username
        )

    val FTP_SERVER_PASSWORD: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_ftp_server_password, R.string.pref_default_value_empty
        )

    val FTP_SERVER_PORT: SettingLiveData<Int> =
        IntegerSettingLiveData(
            R.string.pref_key_ftp_server_port, R.integer.pref_default_value_ftp_server_port
        )

    val FTP_SERVER_HOME_DIRECTORY: SettingLiveData<Path> =
        ParcelValueSettingLiveData(
            R.string.pref_key_ftp_server_home_directory,
            @Suppress("DEPRECATION")
            Paths.get(Environment.getExternalStorageDirectory().absolutePath)
        )

    val FTP_SERVER_WRITABLE: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_ftp_server_writable, R.bool.pref_default_value_ftp_server_writable
        )

    /** A new random user and password every time the FTP server starts, kept only in memory. */
    val FTP_SERVER_TEMPORARY_CREDENTIALS: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_ftp_server_temporary_credentials,
            R.bool.pref_default_value_ftp_server_temporary_credentials
        )

    val THEME_COLOR: SettingLiveData<ThemeColor> =
        EnumSettingLiveData(
            R.string.pref_key_theme_color, R.string.pref_default_value_theme_color,
            ThemeColor::class.java
        )

    val MATERIAL_DESIGN_3: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_material_design_3, R.bool.pref_default_value_material_design_3
        )

    val NIGHT_MODE: SettingLiveData<NightMode> =
        EnumSettingLiveData(
            R.string.pref_key_night_mode, R.string.pref_default_value_night_mode,
            NightMode::class.java
        )

    val BLACK_NIGHT_MODE: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_black_night_mode, R.bool.pref_default_value_black_night_mode
        )

    val FILE_LIST_ANIMATION: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_file_list_animation, R.bool.pref_default_value_file_list_animation
        )

    val FILE_NAME_ELLIPSIZE: SettingLiveData<TextUtils.TruncateAt> =
        EnumSettingLiveData(
            R.string.pref_key_file_name_ellipsize, R.string.pref_default_value_file_name_ellipsize,
            TextUtils.TruncateAt::class.java
        )

    val STANDARD_DIRECTORY_SETTINGS: SettingLiveData<List<StandardDirectorySettings>> =
        ParcelValueSettingLiveData(R.string.pref_key_standard_directory_settings, emptyList())

    val BOOKMARK_DIRECTORIES: SettingLiveData<List<BookmarkDirectory>> =
        ParcelValueSettingLiveData(
            R.string.pref_key_bookmark_directories, listOf(
                BookmarkDirectory(
                    application.getString(R.string.settings_bookmark_directory_screenshots),
                    Paths.get(
                        File(
                            @Suppress("DEPRECATION")
                            Environment.getExternalStoragePublicDirectory(
                                Environment.DIRECTORY_PICTURES
                            ), EnvironmentCompat2.DIRECTORY_SCREENSHOTS
                        ).absolutePath
                    )
                )
            )
        )

    val ROOT_STRATEGY: SettingLiveData<RootStrategy> =
        EnumSettingLiveData(
            R.string.pref_key_root_strategy, R.string.pref_default_value_root_strategy,
            RootStrategy::class.java
        )

    val NATIVE_EXTRACT: SettingLiveData<Boolean> =
        BooleanSettingLiveData(R.string.pref_key_native_extract, R.bool.pref_default_value_native_extract)

    val NATIVE_EXTRACT_ROOT: SettingLiveData<Boolean> =
        BooleanSettingLiveData(R.string.pref_key_native_extract_root, R.bool.pref_default_value_native_extract_root)

    val ARCHIVE_FILE_NAME_ENCODING: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_archive_file_name_encoding,
            R.string.pref_default_value_archive_file_name_encoding
        )

    val OPEN_APK_DEFAULT_ACTION: SettingLiveData<OpenApkDefaultAction> =
        EnumSettingLiveData(
            R.string.pref_key_open_apk_default_action,
            R.string.pref_default_value_open_apk_default_action,
            OpenApkDefaultAction::class.java
        )

    val USE_ROOT_INSTALL: SettingLiveData<Boolean> = BooleanSettingLiveData(
        R.string.pref_key_use_root_install,
        R.bool.pref_default_value_use_root_install
    )

    /** Root/Shizuku installs record Google Play as the installer (`pm install -i`). */
    val INSTALL_AS_PLAY: SettingLiveData<Boolean> = BooleanSettingLiveData(
        R.string.pref_key_install_as_play,
        R.bool.pref_default_value_install_as_play
    )

    /**
     * Any installer package for root/Shizuku installs (`pm install -i`), e.g. the Galaxy Store;
     * empty: [INSTALL_AS_PLAY] decides.
     */
    val INSTALLER_PACKAGE: SettingLiveData<String> = StringSettingLiveData(
        R.string.pref_key_installer_package,
        R.string.pref_default_value_installer_package
    )

    /** Where Applications → Extract APK saves; empty: OM2/apks on the storage. */
    val APK_EXTRACT_DIR: SettingLiveData<String> = StringSettingLiveData(
        R.string.pref_key_apk_extract_dir,
        R.string.pref_default_value_apk_extract_dir
    )

    /** Custom names of the side panel's tools (JSON: resource name → title); see NavigationTitles. */
    val NAVIGATION_TITLES: SettingLiveData<String> = StringSettingLiveData(
        R.string.pref_key_navigation_titles,
        R.string.pref_default_value_navigation_titles
    )

    /** OM's own touch vibrations (selecting, long presses); see Haptics. */
    val VIBRATE_ON_TOUCH: SettingLiveData<Boolean> = BooleanSettingLiveData(
        R.string.pref_key_vibrate_on_touch,
        R.bool.pref_default_value_vibrate_on_touch
    )

    /** A buzz when a copy, move, extraction or other file task finishes. */
    val VIBRATE_ON_JOB_FINISHED: SettingLiveData<Boolean> = BooleanSettingLiveData(
        R.string.pref_key_vibrate_on_job_finished,
        R.bool.pref_default_value_vibrate_on_job_finished
    )

    val USE_SHIZUKU_INSTALL: SettingLiveData<Boolean> = BooleanSettingLiveData(
        R.string.pref_key_use_shizuku_install,
        R.bool.pref_default_value_use_shizuku_install
    )

    val SHOW_PDF_THUMBNAIL_PRE_28: SettingLiveData<Boolean> = BooleanSettingLiveData(
        R.string.pref_key_show_pdf_thumbnail_pre_28,
        R.bool.pref_default_value_show_pdf_thumbnail_pre_28
    )

    val READ_REMOTE_FILES_FOR_THUMBNAIL: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_read_remote_files_for_thumbnail,
            R.bool.pref_default_value_read_remote_files_for_thumbnail
        )

    val AUTO_START_SERVICES: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_auto_start_services,
            R.string.pref_default_value_auto_start_services
        )

    val REQUEST_ROOT_PERMISSION: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_request_root_permission,
            R.bool.pref_default_value_request_root_permission
        )

    val REQUEST_SHELL_PERMISSION: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_request_shell_permission,
            R.bool.pref_default_value_request_shell_permission
        )

    val MAX_LINES_FILE_NAME: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_max_lines_file_name,
            R.string.pref_default_value_max_lines_file_name
        )

    val FILE_LIST_SIZE: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_file_list_size,
            R.string.pref_default_value_file_list_size
        )

    val FILE_LIST_TIME_PREFERENCE: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_file_list_time_preference,
            R.string.pref_default_value_file_list_time_preference
        )

    val DISABLE_PERMISSION_IN_FILE_LIST: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_disable_permission_in_file_list,
            R.bool.pref_default_value_disable_permission_in_file_list
        )

    val DATE_TIME_FORMAT: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_date_time_format,
            R.string.pref_default_value_date_time_format
        )

    /** Icons of folders and files: 0 Classic, 1 3D, 2 Paper (FileIconStyles). */
    val FILE_ICON_STYLE: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_file_icon_style,
            R.string.pref_default_value_file_icon_style
        )

    /** The app's own icons (side bar, bottom and selection bars): 0 Classic, 1 3D, 2 Modern (UiIconStyles). */
    val UI_ICON_STYLE: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_ui_icon_style,
            R.string.pref_default_value_ui_icon_style
        )

    val DUAL_PANEL_CONTRAST: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_dual_panel_contrast,
            R.string.pref_default_value_dual_panel_contrast
        )

    val VISUAL_PERFORMANCE_MODE: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_visual_performance_mode,
            R.bool.pref_default_value_visual_performance_mode
        )

    val THUMBNAIL_LOAD_MODE: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_thumbnail_load_mode,
            R.string.pref_default_value_thumbnail_load_mode
        )

    val FILE_LIST_DIVIDERS: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_file_list_dividers,
            R.bool.pref_default_value_file_list_dividers
        )

    val MOVE_TO_RECYCLE_BIN_ON_DELETE: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_move_to_recycle_bin_on_delete,
            R.bool.pref_default_value_move_to_recycle_bin_on_delete
        )

    val ENABLE_RECYCLE_BIN: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_enable_recycle_bin,
            R.bool.pref_default_value_enable_recycle_bin
        )

    val isRecycleBinActive: Boolean
        get() = MOVE_TO_RECYCLE_BIN_ON_DELETE.valueCompat && ENABLE_RECYCLE_BIN.valueCompat

    val MOVE_TO_RECYCLE_BIN_DEFAULT: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_move_to_recycle_bin_default,
            R.bool.pref_default_value_move_to_recycle_bin_default
        )

    val AUTO_CLEAN_RECYCLE_BIN: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_auto_clean_recycle_bin,
            R.string.pref_default_value_auto_clean_recycle_bin
        )

    val autoCleanRecycleBinDays: Int
        get() = AUTO_CLEAN_RECYCLE_BIN.valueCompat.toIntOrNull() ?: 0

    val SHOW_DELETION_WARNING: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_show_deletion_warning,
            R.bool.pref_default_value_show_deletion_warning
        )

    /** A tap on a file shows Android's app chooser instead of the built-in viewer (#17). */
    val OPEN_FILES_EXTERNALLY: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_open_files_externally,
            R.bool.pref_default_value_open_files_externally
        )

    val SHOW_BOOKMARKS_SIDEBAR: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_show_bookmarks_sidebar,
            R.bool.pref_default_value_show_bookmarks_sidebar
        )

    val ADD_BOOKMARKS_TOP: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_add_bookmarks_top,
            R.bool.pref_default_value_add_bookmarks_top
        )

    /** One panel uses the whole width; a sideways swipe on the list shows the other (user request). */
    val SINGLE_PANEL: SettingLiveData<Boolean> =
        BooleanSettingLiveData(R.string.pref_key_single_panel, R.bool.pref_default_value_single_panel)

    /** Panel A's share of the width in thousandths, left by the resize handle (#19); 0 or 1000 hides a panel. */
    val PANEL_SPLIT: SettingLiveData<Int> =
        IntegerSettingLiveData(R.string.pref_key_panel_split, R.integer.pref_default_value_panel_split)

    /** The handle between the panels that resizes them; off, they share the width equally (#19). */
    val PANEL_RESIZE_HANDLE: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_panel_resize_handle,
            R.bool.pref_default_value_panel_resize_handle
        )

    /** A line in the theme color along the bottom of the active panel, to tell it at a glance (#21). */
    val ACTIVE_PANEL_LINE: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_active_panel_line,
            R.bool.pref_default_value_active_panel_line
        )

    val BOOKMARK_SWIPE_AWARE: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_bookmark_swipe_aware,
            R.bool.pref_default_value_bookmark_swipe_aware
        )

    val ADD_BOTTOM_MARGIN: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_add_bottom_margin,
            R.bool.pref_default_value_add_bottom_margin
        )

    val BOTTOM_MARGIN_SIZE: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_bottom_margin_size,
            R.string.pref_default_value_bottom_margin_size
        )

    val CUSTOM_OPENMANAGER_DIR: SettingLiveData<String> =
        StringSettingLiveData(
            R.string.pref_key_custom_openmanager_dir,
            R.string.pref_default_value_custom_openmanager_dir
        )

    val DEAD_MAN_DFROOT_PROTECTION: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_dead_man_dfroot_protection,
            R.bool.pref_default_value_dead_man_dfroot_protection
        )

    val DEAD_MAN_ROOT_PROTECTION: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_dead_man_root_protection,
            R.bool.pref_default_value_dead_man_root_protection
        )

    val AUTO_CHECK_UPDATES: SettingLiveData<Boolean> =
        BooleanSettingLiveData(
            R.string.pref_key_auto_check_updates,
            R.bool.pref_default_value_auto_check_updates
        )

    val recycleBinDirectory: Path
        get() {
            val base = CUSTOM_OPENMANAGER_DIR.valueCompat.let {
                if (it.startsWith("/sdcard")) {
                    @Suppress("DEPRECATION")
                    it.replaceFirst("/sdcard", Environment.getExternalStorageDirectory().absolutePath)
                } else {
                    @Suppress("DEPRECATION")
                    it.ifEmpty { Environment.getExternalStorageDirectory().absolutePath + "/OM2" }
                }
            }
            return Paths.get(base, ".recycle")
        }
}
