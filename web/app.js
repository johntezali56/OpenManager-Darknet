// OpenManager website: language, pickers that swap a screenshot, menu, reveal on scroll and the
// screenshot viewer. No scroll handlers, no animation loops: after load, nothing runs unless you
// tap something or a section comes into view.
(() => {
  const html = document.documentElement;
  html.classList.add("js");
  const reduceMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;

  const i18n = {
    en: {
      skip: "Skip to content",
      nav_features: "Features", nav_themes: "Themes", nav_new: "What's new", nav_zones: "Tour",
      nav_languages: "Languages", nav_download: "Download",
      hero_tag: "Free · No ads · GPLv3",
      hero_title: "Your files, your VPS and your APKs in one app",
      hero_lead: "A dual-panel file manager for Android and a free alternative to MT Manager: an SSH terminal with your server's files, a PDF reader, a gallery, APK tools, DEX/Smali editing and full control with root or Shizuku.",
      btn_download: "Download APK", btn_apk: "APK", btn_source: "Source code on GitHub", prev: "Previous", next: "Next", btn_issue: "Report",
      fact_size: "APK", fact_langs: "languages", fact_icons: "icon styles", fact_ads: "ads", badge_new: "New",
      themes_title: "Themes: dark, AMOLED, light and Material 3",
      themes_sub: "Change the look with one tap in Settings → Appearance. AMOLED uses pure black to save battery on OLED screens.",
      t_dark: "Dark", t_light: "Light", md3_title: "Material 3 in your color",
      icons_title: "Six icon styles",
      icons_sub: "Every file type has its own icon drawn for OpenManager: APK, DEX, .so, databases, fonts, books, spreadsheets… Pick a style and the bottom bar and side menu follow it.",
      is_classic: "Classic", is_paper: "Paper", is_desktop: "Desktop",
      feat_title: "Everything you need, for free",
      feat_sub: "The main features are checked on a real emulator before every release.",
      f1_t: "Dual panels and bookmarks", f1_d: "Two folders at once, copy and move between them, ‹ › history and a bookmarks panel when you swipe up on the bottom bar, with home-screen shortcuts.",
      f4_t: "Photos, 4K video and gallery", f4_d: "12 MP photos in tiles with their EXIF rotation, 4K and AV1 video that adapts to your phone, and a per-folder gallery view with the resolution (4K, 2K, 1080p).",
      f3_t: "PDF reader", f3_d: "Whole-document zoom with sharp text, remembers the last page of every PDF, night and sepia modes, and keep-screen-on.",
      fe_t: "Code editor", fe_d: "Syntax highlighting, several open files with a side list and Minimize like MT Manager, your own font and colors, and a .bak copy on save.",
      fz_t: "Native archives", fz_d: "ZIP (AES too), 7z, tar, gz, bz2, xz and zst with a Rust engine: parallel extraction, .zip creation and trap paths (Zip Slip) blocked.",
      fv_t: "Private vault", fv_d: "Videos encrypted as .om4 behind a secret gesture and your password, large thumbnails with their quality (4K, FHD), and screenshots blocked.",
      f5_t: "Reverse engineering", f5_d: "DEX/Smali editor, JADX decompiler, HEX editor with data inspector, ARSC and AXML, Apktool and file comparison.",
      f6_t: "APK tools", f6_d: "Install APKs and splits, AntiSplit, sign with V1/V2/V3, generate keys, quick edit of name, icon and package. 1 GB APKs open at once.",
      fs_t: "SQLite databases", fs_d: "Edit the cells of any .db, other apps' too with root: saving keeps the -wal, the owner, the permissions and the SELinux context.",
      f7_t: "Root and Shizuku, with a safety net", f7_d: "Magisk, KernelSU, APatch and Shizuku. Dead Man and DFRoot protection stops mass deletions and writes to partitions before they happen.",
      fp_t: "Protected run", fp_d: "Run binaries and scripts watched by om-sentinel in a private folder and get a clear traffic light: all good, attention or threat blocked.",
      fb_t: "Apps and bloatware", fb_d: "Finds your brand's bloatware with the UAD-ng list and its level (recommended, advanced, expert, unsafe), and removes it with root or Shizuku.",
      f9_t: "Running apps", f9_d: "Real RAM (PSS) of the app and your scripts without root; with root, every process and what is heating the phone: CPU, brightness, charging and GPU.",
      f8_t: "Ultra RAM mode", f8_d: "For phones with little memory: minimal caches, no animations, and light cached thumbnails only if you want them.",
      f2_t: "SSH terminal and your VPS files", f2_d: "SSH and Telnet with keys, and the server's files over SFTP on the same session: no second login, and it recovers by itself from network drops.",
      f10_t: "Access from your PC", f10_d: "Manage the phone's files from the computer's browser with a code, or share over FTP. SMB, WebDAV and SFTP too.",
      new_title: "What's new", new_sub: "What the latest releases brought, as it looks in the app.",
      n_vault: "Vault with large thumbnails and their quality", n_prun: "Protected run: threat blocked", n_bloat: "Bloatware with its risk level",
      n_sqlite: "SQLite viewer and editor", n_drawer: "Side menu with 3D icons",
      zones_title: "Take the tour", zones_sub: "Swipe to see each part. Tap a screenshot to see it large.",
      z_gallery: "Gallery view with resolution", z_bookmarks: "Bookmarks panel", z_drawer: "Side menu", z_terminal: "Terminal",
      z_apk: "APK information", z_editor: "Code editor", z_pdf: "PDF reader", z_running: "Running apps and temperature", z_settings: "Settings",
      lang_title: "In your language, for real",
      lang_sub: "Every new text arrives in all 7 languages at once, and a test blocks a release if one is missing. Pick one to see the app:",
      s3: "Settings search in every language.",
      s7: "Warnings, errors and notifications are translated too, not just the menus.",
      dl_title: "Download and install",
      d1: "Open the latest release page and download <b>OpenManager-…-release.apk</b>.",
      d2: "Install it (allow installs from your browser if Android asks).",
      d3: "Next versions are offered inside the app: Settings → Check for updates.",
      build_title: "Build from source",
      nav_video: "Video", video_title: "See it in action", video_sub: "One minute with the dual pane, APK editing, safe root, the terminal and the .om4 vault.", video_play: "Play the video", v_wide: "Landscape", v_tall: "Portrait", video_dl: "Download MP4",
      foot: "OpenManager is free software (GPLv3). It collects no data."
    },
    zh: {
      skip: "跳到内容",
      nav_features: "功能", nav_themes: "主题", nav_new: "新功能", nav_zones: "浏览", nav_languages: "语言", nav_download: "下载",
      hero_tag: "免费 · 无广告 · GPLv3",
      hero_title: "文件、VPS 和 APK，一个应用全搞定",
      hero_lead: "适用于 Android 的双窗口文件管理器，MT 管理器的免费替代品：带服务器文件的 SSH 终端、PDF 阅读器、图库、APK 工具、DEX/Smali 编辑，并可通过 Root 或 Shizuku 全面掌控。",
      btn_download: "下载 APK", btn_apk: "APK", btn_source: "GitHub 上的源代码", prev: "上一张", next: "下一张", btn_issue: "反馈",
      fact_size: "APK", fact_langs: "种语言", fact_icons: "种图标风格", fact_ads: "广告", badge_new: "新",
      themes_title: "主题：深色、AMOLED、浅色与 Material 3",
      themes_sub: "在 设置 → 外观 中一键切换。AMOLED 使用纯黑，在 OLED 屏幕上更省电。",
      t_dark: "深色", t_light: "浅色", md3_title: "使用你喜欢颜色的 Material 3",
      icons_title: "六种图标风格",
      icons_sub: "每种文件类型都有为 OpenManager 绘制的专属图标：APK、DEX、.so、数据库、字体、电子书、表格……选择一种风格，底部栏和侧边菜单也会随之改变。",
      is_classic: "经典", is_paper: "纸张", is_desktop: "桌面",
      feat_title: "所需功能一应俱全，全部免费",
      feat_sub: "每个版本发布前，主要功能都会在真实模拟器上检查。",
      f1_t: "双窗口与书签", f1_d: "同时打开两个文件夹，在其间复制和移动，‹ › 历史记录，在底部栏上滑打开书签面板，还可添加到主屏幕。",
      f4_t: "照片、4K 视频与图库", f4_d: "1200 万像素照片分块显示并保留 EXIF 旋转，4K 与 AV1 视频自适应手机，按文件夹的图库视图并标注分辨率（4K、2K、1080p）。",
      f3_t: "PDF 阅读器", f3_d: "整篇文档缩放且文字清晰，记住每个 PDF 的最后一页，夜间和护眼模式，可保持屏幕常亮。",
      fe_t: "代码编辑器", fe_d: "语法高亮，像 MT 管理器一样用侧边列表打开多个文件并可最小化，自定义字体和颜色，保存时生成 .bak 备份。",
      fz_t: "原生压缩包", fz_d: "使用 Rust 引擎处理 ZIP（含 AES）、7z、tar、gz、bz2、xz 和 zst：并行解压、创建 .zip，并拦截恶意路径（Zip Slip）。",
      fv_t: "私密保险箱", fv_d: "视频加密为 .om4，通过秘密手势和密码进入，大缩略图标注画质（4K、FHD），并禁止截屏。",
      f5_t: "逆向工程", f5_d: "DEX/Smali 编辑器、JADX 反编译器、带数据检查器的 HEX 编辑器、ARSC 与 AXML、Apktool 及文件比较。",
      f6_t: "APK 工具", f6_d: "安装 APK 与拆分包、AntiSplit、V1/V2/V3 签名、生成密钥、快速修改名称、图标和包名。1 GB 的 APK 也能瞬间打开。",
      fs_t: "SQLite 数据库", fs_d: "编辑任意 .db 的单元格，有 Root 时也可编辑其他应用的数据库：保存时保留 -wal、所有者、权限和 SELinux 上下文。",
      f7_t: "Root 与 Shizuku，并有安全保护", f7_d: "支持 Magisk、KernelSU、APatch 和 Shizuku。Dead Man 与 DFRoot 保护会在批量删除和写入分区之前将其拦截。",
      fp_t: "受保护运行", fp_d: "在私有文件夹中由 om-sentinel 监控运行二进制文件和脚本，并给出清晰的红绿灯结果：一切正常、需注意或已拦截威胁。",
      fb_t: "应用与预装软件", fb_d: "使用 UAD-ng 列表找出你品牌的预装软件及其级别（推荐、进阶、专家、不安全），并通过 Root 或 Shizuku 移除。",
      f9_t: "运行中的应用", f9_d: "无需 Root 即可查看本应用及脚本的真实内存（PSS）；有 Root 时显示所有进程，以及让手机发热的原因：CPU、亮度、充电和 GPU。",
      f8_t: "Ultra RAM 模式", f8_d: "适合内存较小的手机：最小缓存、无动画，仅在需要时显示轻量并缓存的缩略图。",
      f2_t: "SSH 终端与 VPS 文件", f2_d: "支持密钥的 SSH 和 Telnet，并在同一会话上通过 SFTP 访问服务器文件：无需再次登录，网络中断后自动恢复。",
      f10_t: "从电脑访问", f10_d: "在电脑浏览器中凭代码管理手机文件，或通过 FTP 共享。也支持 SMB、WebDAV 和 SFTP。",
      new_title: "最新功能", new_sub: "最近几个版本带来的新功能，与应用中的实际效果一致。",
      n_vault: "保险箱大缩略图及画质", n_prun: "受保护运行：已拦截威胁", n_bloat: "预装软件及其风险级别",
      n_sqlite: "SQLite 查看器与编辑器", n_drawer: "带 3D 图标的侧边菜单",
      zones_title: "浏览应用", zones_sub: "滑动查看各个部分。点按截图可放大查看。",
      z_gallery: "带分辨率的图库视图", z_bookmarks: "书签面板", z_drawer: "侧边菜单", z_terminal: "终端",
      z_apk: "APK 信息", z_editor: "代码编辑器", z_pdf: "PDF 阅读器", z_running: "运行中的应用与温度", z_settings: "设置",
      lang_title: "真正使用你的语言",
      lang_sub: "每条新文本都会同时提供 7 种语言，缺少任何一种都会被测试阻止发布。选择一种语言查看应用：",
      s3: "支持所有语言的设置搜索。",
      s7: "提示、错误和通知也都已翻译，而不仅仅是菜单。",
      dl_title: "下载与安装",
      d1: "打开最新版本页面，下载 <b>OpenManager-…-release.apk</b>。",
      d2: "安装（如 Android 提示，请允许从浏览器安装）。",
      d3: "之后的版本会在应用内提示：设置 → 检查更新。",
      build_title: "从源代码编译",
      nav_video: "视频", video_title: "看看实际效果", video_sub: "一分钟了解双面板、APK 编辑、安全 root、终端和 .om4 保险库（视频为英文）。", video_play: "播放视频", v_wide: "横屏", v_tall: "竖屏", video_dl: "下载 MP4",
      foot: "OpenManager 是自由软件（GPLv3），不收集任何数据。"
    },
    ru: {
      skip: "Перейти к содержимому",
      nav_features: "Возможности", nav_themes: "Темы", nav_new: "Что нового", nav_zones: "Обзор",
      nav_languages: "Языки", nav_download: "Скачать",
      hero_tag: "Бесплатно · Без рекламы · GPLv3",
      hero_title: "Ваши файлы, VPS и APK в одном приложении",
      hero_lead: "Двухпанельный файловый менеджер для Android и бесплатная альтернатива MT Manager: SSH-терминал с файлами вашего сервера, просмотр PDF, галерея, инструменты для APK, редактирование DEX/Smali и полный контроль с root или Shizuku.",
      btn_download: "Скачать APK", btn_apk: "APK", btn_source: "Исходный код на GitHub", prev: "Назад", next: "Далее", btn_issue: "Сообщить",
      fact_size: "APK", fact_langs: "языков", fact_icons: "стилей значков", fact_ads: "рекламы", badge_new: "Новое",
      themes_title: "Темы: тёмная, AMOLED, светлая и Material 3",
      themes_sub: "Меняйте оформление одним касанием в Настройки → Внешний вид. AMOLED использует чистый чёрный и экономит заряд на OLED-экранах.",
      t_dark: "Тёмная", t_light: "Светлая", md3_title: "Material 3 в вашем цвете",
      icons_title: "Шесть стилей значков",
      icons_sub: "У каждого типа файлов свой значок, нарисованный для OpenManager: APK, DEX, .so, базы данных, шрифты, книги, таблицы… Выберите стиль — нижняя панель и боковое меню последуют за ним.",
      is_classic: "Классика", is_paper: "Бумага", is_desktop: "Десктоп",
      feat_title: "Всё необходимое — бесплатно",
      feat_sub: "Основные функции проверяются на настоящем эмуляторе перед каждым выпуском.",
      f1_t: "Две панели и закладки", f1_d: "Две папки одновременно, копирование и перемещение между ними, история ‹ › и панель закладок по свайпу вверх по нижней панели, с ярлыками на рабочем столе.",
      f4_t: "Фото, 4K-видео и галерея", f4_d: "Фото на 12 Мп плитками с поворотом из EXIF, видео 4K и AV1, подстроенное под ваш телефон, и вид галереи для папки с разрешением (4K, 2K, 1080p).",
      f3_t: "Просмотр PDF", f3_d: "Масштаб всего документа с чётким текстом, запоминает последнюю страницу каждого PDF, ночной режим и сепия, экран не гаснет.",
      fe_t: "Редактор кода", fe_d: "Подсветка синтаксиса, несколько открытых файлов со списком сбоку и сворачиванием, как в MT Manager, свой шрифт и цвета, копия .bak при сохранении.",
      fz_t: "Встроенные архивы", fz_d: "ZIP (и AES), 7z, tar, gz, bz2, xz и zst на движке Rust: параллельная распаковка, создание .zip и блокировка вредных путей (Zip Slip).",
      fv_t: "Личное хранилище", fv_d: "Видео, зашифрованные в .om4, за секретным жестом и вашим паролем, крупные миниатюры с качеством (4K, FHD) и запрет снимков экрана.",
      f5_t: "Реверс-инжиниринг", f5_d: "Редактор DEX/Smali, декомпилятор JADX, HEX-редактор с инспектором данных, ARSC и AXML, Apktool и сравнение файлов.",
      f6_t: "Инструменты APK", f6_d: "Установка APK и сплитов, AntiSplit, подпись V1/V2/V3, создание ключей, быстрая правка имени, значка и пакета. APK на 1 ГБ открываются сразу.",
      fs_t: "Базы SQLite", fs_d: "Правка ячеек любого .db, с root — и других приложений: при сохранении сохраняются -wal, владелец, права и контекст SELinux.",
      f7_t: "Root и Shizuku со страховкой", f7_d: "Magisk, KernelSU, APatch и Shizuku. Защита Dead Man и DFRoot останавливает массовое удаление и запись в разделы до того, как они произойдут.",
      fp_t: "Защищённый запуск", fp_d: "Запускайте бинарники и скрипты под наблюдением om-sentinel в отдельной папке и получайте понятный светофор: всё хорошо, внимание или угроза заблокирована.",
      fb_t: "Приложения и мусорный софт", fb_d: "Находит предустановленный мусор вашего бренда по списку UAD-ng с уровнем (рекомендуется, продвинутый, эксперт, опасно) и удаляет его с root или Shizuku.",
      f9_t: "Запущенные приложения", f9_d: "Реальная RAM (PSS) приложения и ваших скриптов без root; с root — все процессы и то, что греет телефон: CPU, яркость, зарядка и GPU.",
      f8_t: "Режим Ultra RAM", f8_d: "Для телефонов с малым объёмом памяти: минимальные кэши, без анимаций и лёгкие кэшированные миниатюры, только если вы их включите.",
      f2_t: "SSH-терминал и файлы VPS", f2_d: "SSH и Telnet с ключами и файлы сервера по SFTP в той же сессии: без второго входа, и соединение само восстанавливается после обрывов сети.",
      f10_t: "Доступ с компьютера", f10_d: "Управляйте файлами телефона из браузера компьютера по коду или делитесь ими по FTP. Также SMB, WebDAV и SFTP.",
      new_title: "Что нового", new_sub: "Что принесли последние версии — так, как это выглядит в приложении.",
      n_vault: "Хранилище с крупными миниатюрами и их качеством", n_prun: "Защищённый запуск: угроза заблокирована", n_bloat: "Мусорный софт с уровнем риска",
      n_sqlite: "Просмотр и правка SQLite", n_drawer: "Боковое меню с 3D-значками",
      zones_title: "Обзор приложения", zones_sub: "Листайте, чтобы увидеть каждую часть. Нажмите на снимок, чтобы открыть его крупно.",
      z_gallery: "Галерея с разрешением", z_bookmarks: "Панель закладок", z_drawer: "Боковое меню", z_terminal: "Терминал",
      z_apk: "Сведения об APK", z_editor: "Редактор кода", z_pdf: "Просмотр PDF", z_running: "Запущенные приложения и температура", z_settings: "Настройки",
      lang_title: "На вашем языке — по-настоящему",
      lang_sub: "Каждый новый текст сразу выходит на всех 7 языках, а тест не даёт выпустить версию, если чего-то не хватает. Выберите язык, чтобы увидеть приложение:",
      s3: "Поиск по настройкам на любом языке.",
      s7: "Переведены и предупреждения, ошибки и уведомления, а не только меню.",
      dl_title: "Скачать и установить",
      d1: "Откройте страницу последнего выпуска и скачайте <b>OpenManager-…-release.apk</b>.",
      d2: "Установите его (разрешите установку из браузера, если Android спросит).",
      d3: "Следующие версии предлагаются в самом приложении: Настройки → Проверить обновления.",
      build_title: "Сборка из исходников",
      nav_video: "Видео", video_title: "Посмотрите в деле", video_sub: "Минута о двух панелях, правке APK, безопасном root, терминале и хранилище .om4 (видео на английском).", video_play: "Воспроизвести видео", v_wide: "Горизонтально", v_tall: "Вертикально", video_dl: "Скачать MP4",
      foot: "OpenManager — свободное ПО (GPLv3). Никаких данных не собирает."
    },
    pt: {
      skip: "Pular para o conteúdo",
      nav_features: "Recursos", nav_themes: "Temas", nav_new: "Novidades", nav_zones: "Tour",
      nav_languages: "Idiomas", nav_download: "Baixar",
      hero_tag: "Grátis · Sem anúncios · GPLv3",
      hero_title: "Seus arquivos, sua VPS e seus APKs em um só app",
      hero_lead: "Um gerenciador de arquivos de painel duplo para Android e uma alternativa gratuita ao MT Manager: terminal SSH com os arquivos do seu servidor, leitor de PDF, galeria, ferramentas de APK, edição de DEX/Smali e controle total com root ou Shizuku.",
      btn_download: "Baixar APK", btn_apk: "APK", btn_source: "Código-fonte no GitHub", prev: "Anterior", next: "Próximo", btn_issue: "Reportar",
      fact_size: "APK", fact_langs: "idiomas", fact_icons: "estilos de ícones", fact_ads: "anúncios", badge_new: "Novo",
      themes_title: "Temas: escuro, AMOLED, claro e Material 3",
      themes_sub: "Mude a aparência com um toque em Configurações → Aparência. O AMOLED usa preto puro para poupar bateria em telas OLED.",
      t_dark: "Escuro", t_light: "Claro", md3_title: "Material 3 na sua cor",
      icons_title: "Seis estilos de ícones",
      icons_sub: "Cada tipo de arquivo tem seu próprio ícone desenhado para o OpenManager: APK, DEX, .so, bancos de dados, fontes, livros, planilhas… Escolha um estilo e a barra inferior e o menu lateral o acompanham.",
      is_classic: "Clássico", is_paper: "Papel", is_desktop: "Desktop",
      feat_title: "Tudo o que você precisa, de graça",
      feat_sub: "Os principais recursos são verificados em um emulador real antes de cada versão.",
      f1_t: "Painel duplo e favoritos", f1_d: "Duas pastas ao mesmo tempo, copiar e mover entre elas, histórico ‹ › e um painel de favoritos ao deslizar para cima na barra inferior, com atalhos na tela inicial.",
      f4_t: "Fotos, vídeo 4K e galeria", f4_d: "Fotos de 12 MP em blocos com a rotação EXIF, vídeo 4K e AV1 que se adapta ao seu celular e uma visualização em galeria por pasta com a resolução (4K, 2K, 1080p).",
      f3_t: "Leitor de PDF", f3_d: "Zoom no documento inteiro com texto nítido, lembra a última página de cada PDF, modos noturno e sépia, e tela sempre ligada.",
      fe_t: "Editor de código", fe_d: "Destaque de sintaxe, vários arquivos abertos com lista lateral e Minimizar como no MT Manager, sua própria fonte e cores, e uma cópia .bak ao salvar.",
      fz_t: "Arquivos compactados nativos", fz_d: "ZIP (com AES também), 7z, tar, gz, bz2, xz e zst com motor em Rust: extração paralela, criação de .zip e caminhos maliciosos (Zip Slip) bloqueados.",
      fv_t: "Cofre privado", fv_d: "Vídeos criptografados como .om4 atrás de um gesto secreto e da sua senha, miniaturas grandes com a qualidade (4K, FHD) e capturas de tela bloqueadas.",
      f5_t: "Engenharia reversa", f5_d: "Editor DEX/Smali, descompilador JADX, editor HEX com inspetor de dados, ARSC e AXML, Apktool e comparação de arquivos.",
      f6_t: "Ferramentas de APK", f6_d: "Instale APKs e splits, AntiSplit, assine com V1/V2/V3, gere chaves, edição rápida de nome, ícone e pacote. APKs de 1 GB abrem na hora.",
      fs_t: "Bancos SQLite", fs_d: "Edite as células de qualquer .db, de outros apps também com root: salvar mantém o -wal, o dono, as permissões e o contexto SELinux.",
      f7_t: "Root e Shizuku, com rede de segurança", f7_d: "Magisk, KernelSU, APatch e Shizuku. A proteção Dead Man e DFRoot impede exclusões em massa e gravações em partições antes que aconteçam.",
      fp_t: "Execução protegida", fp_d: "Execute binários e scripts vigiados pelo om-sentinel em uma pasta privada e receba um semáforo claro: tudo certo, atenção ou ameaça bloqueada.",
      fb_t: "Apps e bloatware", fb_d: "Encontra o bloatware da sua marca com a lista UAD-ng e o nível (recomendado, avançado, especialista, inseguro) e o remove com root ou Shizuku.",
      f9_t: "Apps em execução", f9_d: "RAM real (PSS) do app e dos seus scripts sem root; com root, todos os processos e o que está esquentando o celular: CPU, brilho, carregamento e GPU.",
      f8_t: "Modo Ultra RAM", f8_d: "Para celulares com pouca memória: caches mínimos, sem animações e miniaturas leves em cache só se você quiser.",
      f2_t: "Terminal SSH e os arquivos da sua VPS", f2_d: "SSH e Telnet com chaves, e os arquivos do servidor por SFTP na mesma sessão: sem segundo login, e se recupera sozinho de quedas de rede.",
      f10_t: "Acesso pelo PC", f10_d: "Gerencie os arquivos do celular pelo navegador do computador com um código, ou compartilhe por FTP. SMB, WebDAV e SFTP também.",
      new_title: "Novidades", new_sub: "O que as últimas versões trouxeram, como aparece no app.",
      n_vault: "Cofre com miniaturas grandes e sua qualidade", n_prun: "Execução protegida: ameaça bloqueada", n_bloat: "Bloatware com nível de risco",
      n_sqlite: "Visualizador e editor SQLite", n_drawer: "Menu lateral com ícones 3D",
      zones_title: "Faça o tour", zones_sub: "Deslize para ver cada parte. Toque em uma captura para vê-la grande.",
      z_gallery: "Galeria com resolução", z_bookmarks: "Painel de favoritos", z_drawer: "Menu lateral", z_terminal: "Terminal",
      z_apk: "Informações do APK", z_editor: "Editor de código", z_pdf: "Leitor de PDF", z_running: "Apps em execução e temperatura", z_settings: "Configurações",
      lang_title: "No seu idioma, de verdade",
      lang_sub: "Cada texto novo chega nos 7 idiomas ao mesmo tempo, e um teste impede a publicação se faltar algum. Escolha um para ver o app:",
      s3: "Busca nas configurações em todos os idiomas.",
      s7: "Avisos, erros e notificações também traduzidos, não só os menus.",
      dl_title: "Baixar e instalar",
      d1: "Abra a página da versão mais recente e baixe <b>OpenManager-…-release.apk</b>.",
      d2: "Instale (permita instalações pelo navegador se o Android pedir).",
      d3: "As próximas versões são oferecidas dentro do app: Configurações → Verificar atualizações.",
      build_title: "Compilar do código-fonte",
      nav_video: "Vídeo", video_title: "Veja em ação", video_sub: "Um minuto com o painel duplo, a edição de APK, o root seguro, o terminal e o cofre .om4 (vídeo em inglês).", video_play: "Reproduzir o vídeo", v_wide: "Horizontal", v_tall: "Vertical", video_dl: "Baixar MP4",
      foot: "OpenManager é software livre (GPLv3). Não coleta nenhum dado."
    },
    id: {
      skip: "Langsung ke konten",
      nav_features: "Fitur", nav_themes: "Tema", nav_new: "Yang baru", nav_zones: "Tur",
      nav_languages: "Bahasa", nav_download: "Unduh",
      hero_tag: "Gratis · Tanpa iklan · GPLv3",
      hero_title: "File, VPS, dan APK Anda dalam satu aplikasi",
      hero_lead: "Pengelola file panel ganda untuk Android dan alternatif gratis untuk MT Manager: terminal SSH dengan file server Anda, pembaca PDF, galeri, alat APK, pengeditan DEX/Smali, dan kontrol penuh dengan root atau Shizuku.",
      btn_download: "Unduh APK", btn_apk: "APK", btn_source: "Kode sumber di GitHub", prev: "Sebelumnya", next: "Berikutnya", btn_issue: "Laporkan",
      fact_size: "APK", fact_langs: "bahasa", fact_icons: "gaya ikon", fact_ads: "iklan", badge_new: "Baru",
      themes_title: "Tema: gelap, AMOLED, terang, dan Material 3",
      themes_sub: "Ubah tampilan dengan sekali ketuk di Setelan → Tampilan. AMOLED memakai hitam pekat untuk menghemat baterai di layar OLED.",
      t_dark: "Gelap", t_light: "Terang", md3_title: "Material 3 dengan warna Anda",
      icons_title: "Enam gaya ikon",
      icons_sub: "Setiap jenis file punya ikon sendiri yang digambar untuk OpenManager: APK, DEX, .so, basis data, font, buku, spreadsheet… Pilih gaya, dan bilah bawah serta menu samping ikut berubah.",
      is_classic: "Klasik", is_paper: "Kertas", is_desktop: "Desktop",
      feat_title: "Semua yang Anda butuhkan, gratis",
      feat_sub: "Fitur utama diperiksa di emulator sungguhan sebelum setiap rilis.",
      f1_t: "Panel ganda dan bookmark", f1_d: "Dua folder sekaligus, salin dan pindahkan di antaranya, riwayat ‹ › dan panel bookmark saat menggeser ke atas di bilah bawah, dengan pintasan di layar utama.",
      f4_t: "Foto, video 4K, dan galeri", f4_d: "Foto 12 MP dalam ubin dengan rotasi EXIF-nya, video 4K dan AV1 yang menyesuaikan dengan ponsel Anda, dan tampilan galeri per folder dengan resolusinya (4K, 2K, 1080p).",
      f3_t: "Pembaca PDF", f3_d: "Zoom seluruh dokumen dengan teks tajam, mengingat halaman terakhir tiap PDF, mode malam dan sepia, serta layar tetap menyala.",
      fe_t: "Editor kode", fe_d: "Penyorotan sintaks, beberapa file terbuka dengan daftar samping dan Minimalkan seperti MT Manager, font dan warna pilihan Anda, serta salinan .bak saat menyimpan.",
      fz_t: "Arsip bawaan", fz_d: "ZIP (juga AES), 7z, tar, gz, bz2, xz, dan zst dengan mesin Rust: ekstraksi paralel, pembuatan .zip, dan jalur jebakan (Zip Slip) diblokir.",
      fv_t: "Brankas pribadi", fv_d: "Video terenkripsi sebagai .om4 di balik gerakan rahasia dan kata sandi Anda, thumbnail besar dengan kualitasnya (4K, FHD), dan tangkapan layar diblokir.",
      f5_t: "Rekayasa balik", f5_d: "Editor DEX/Smali, dekompiler JADX, editor HEX dengan inspektur data, ARSC dan AXML, Apktool, dan perbandingan file.",
      f6_t: "Alat APK", f6_d: "Pasang APK dan split, AntiSplit, tanda tangan V1/V2/V3, buat kunci, edit cepat nama, ikon, dan paket. APK 1 GB langsung terbuka.",
      fs_t: "Basis data SQLite", fs_d: "Edit sel di .db mana pun, milik aplikasi lain juga dengan root: menyimpan tetap mempertahankan -wal, pemilik, izin, dan konteks SELinux.",
      f7_t: "Root dan Shizuku, dengan jaring pengaman", f7_d: "Magisk, KernelSU, APatch, dan Shizuku. Perlindungan Dead Man dan DFRoot menghentikan penghapusan massal dan penulisan ke partisi sebelum terjadi.",
      fp_t: "Eksekusi terlindungi", fp_d: "Jalankan biner dan skrip yang diawasi om-sentinel di folder pribadi dan dapatkan lampu lalu lintas yang jelas: semua aman, perhatian, atau ancaman diblokir.",
      fb_t: "Aplikasi dan bloatware", fb_d: "Menemukan bloatware merek Anda dengan daftar UAD-ng beserta levelnya (disarankan, lanjutan, ahli, tidak aman), lalu menghapusnya dengan root atau Shizuku.",
      f9_t: "Aplikasi yang berjalan", f9_d: "RAM nyata (PSS) aplikasi dan skrip Anda tanpa root; dengan root, setiap proses dan apa yang membuat ponsel panas: CPU, kecerahan, pengisian daya, dan GPU.",
      f8_t: "Mode Ultra RAM", f8_d: "Untuk ponsel dengan memori kecil: cache minimal, tanpa animasi, dan thumbnail ringan yang di-cache hanya jika Anda mau.",
      f2_t: "Terminal SSH dan file VPS Anda", f2_d: "SSH dan Telnet dengan kunci, dan file server lewat SFTP di sesi yang sama: tanpa login kedua, dan pulih sendiri saat jaringan terputus.",
      f10_t: "Akses dari PC", f10_d: "Kelola file ponsel dari browser komputer dengan kode, atau bagikan lewat FTP. Juga SMB, WebDAV, dan SFTP.",
      new_title: "Yang baru", new_sub: "Apa yang dibawa rilis terbaru, seperti yang terlihat di aplikasi.",
      n_vault: "Brankas dengan thumbnail besar dan kualitasnya", n_prun: "Eksekusi terlindungi: ancaman diblokir", n_bloat: "Bloatware dengan tingkat risikonya",
      n_sqlite: "Penampil dan editor SQLite", n_drawer: "Menu samping dengan ikon 3D",
      zones_title: "Ikuti tur", zones_sub: "Geser untuk melihat setiap bagian. Ketuk tangkapan layar untuk melihatnya besar.",
      z_gallery: "Galeri dengan resolusi", z_bookmarks: "Panel bookmark", z_drawer: "Menu samping", z_terminal: "Terminal",
      z_apk: "Informasi APK", z_editor: "Editor kode", z_pdf: "Pembaca PDF", z_running: "Aplikasi berjalan dan suhu", z_settings: "Setelan",
      lang_title: "Dalam bahasa Anda, sungguhan",
      lang_sub: "Setiap teks baru hadir dalam 7 bahasa sekaligus, dan sebuah tes mencegah rilis jika ada yang kurang. Pilih satu untuk melihat aplikasinya:",
      s3: "Pencarian setelan dalam setiap bahasa.",
      s7: "Peringatan, kesalahan, dan notifikasi juga diterjemahkan, bukan hanya menu.",
      dl_title: "Unduh dan pasang",
      d1: "Buka halaman rilis terbaru dan unduh <b>OpenManager-…-release.apk</b>.",
      d2: "Pasang (izinkan pemasangan dari browser jika Android meminta).",
      d3: "Versi berikutnya ditawarkan di dalam aplikasi: Setelan → Periksa pembaruan.",
      build_title: "Bangun dari kode sumber",
      nav_video: "Video", video_title: "Lihat cara kerjanya", video_sub: "Satu menit tentang panel ganda, pengeditan APK, root yang aman, terminal, dan brankas .om4 (video berbahasa Inggris).", video_play: "Putar video", v_wide: "Lanskap", v_tall: "Potret", video_dl: "Unduh MP4",
      foot: "OpenManager adalah perangkat lunak bebas (GPLv3). Tidak mengumpulkan data apa pun."
    },
    vi: {
      skip: "Chuyển đến nội dung",
      nav_features: "Tính năng", nav_themes: "Giao diện", nav_new: "Có gì mới", nav_zones: "Tham quan",
      nav_languages: "Ngôn ngữ", nav_download: "Tải về",
      hero_tag: "Miễn phí · Không quảng cáo · GPLv3",
      hero_title: "Tệp, VPS và APK của bạn trong một ứng dụng",
      hero_lead: "Trình quản lý tệp hai bảng cho Android và là lựa chọn miễn phí thay cho MT Manager: terminal SSH với tệp trên máy chủ của bạn, trình đọc PDF, thư viện ảnh, công cụ APK, chỉnh sửa DEX/Smali và toàn quyền điều khiển với root hoặc Shizuku.",
      btn_download: "Tải APK", btn_apk: "APK", btn_source: "Mã nguồn trên GitHub", prev: "Trước", next: "Tiếp", btn_issue: "Báo lỗi",
      fact_size: "APK", fact_langs: "ngôn ngữ", fact_icons: "kiểu biểu tượng", fact_ads: "quảng cáo", badge_new: "Mới",
      themes_title: "Giao diện: tối, AMOLED, sáng và Material 3",
      themes_sub: "Đổi giao diện chỉ với một chạm trong Cài đặt → Giao diện. AMOLED dùng màu đen tuyền để tiết kiệm pin trên màn hình OLED.",
      t_dark: "Tối", t_light: "Sáng", md3_title: "Material 3 theo màu của bạn",
      icons_title: "Sáu kiểu biểu tượng",
      icons_sub: "Mỗi loại tệp có biểu tượng riêng được vẽ cho OpenManager: APK, DEX, .so, cơ sở dữ liệu, phông chữ, sách, bảng tính… Chọn một kiểu, thanh dưới và menu bên sẽ đổi theo.",
      is_classic: "Cổ điển", is_paper: "Giấy", is_desktop: "Máy tính",
      feat_title: "Mọi thứ bạn cần, miễn phí",
      feat_sub: "Các tính năng chính được kiểm tra trên trình giả lập thật trước mỗi bản phát hành.",
      f1_t: "Hai bảng và dấu trang", f1_d: "Hai thư mục cùng lúc, sao chép và di chuyển giữa chúng, lịch sử ‹ › và bảng dấu trang khi vuốt lên trên thanh dưới, kèm lối tắt trên màn hình chính.",
      f4_t: "Ảnh, video 4K và thư viện", f4_d: "Ảnh 12 MP theo ô với hướng xoay EXIF, video 4K và AV1 tự thích ứng với điện thoại của bạn, và chế độ xem thư viện theo thư mục kèm độ phân giải (4K, 2K, 1080p).",
      f3_t: "Trình đọc PDF", f3_d: "Phóng to cả tài liệu với chữ sắc nét, nhớ trang cuối của mỗi PDF, chế độ ban đêm và sepia, và giữ màn hình luôn sáng.",
      fe_t: "Trình soạn thảo mã", fe_d: "Tô màu cú pháp, mở nhiều tệp với danh sách bên cạnh và Thu nhỏ như MT Manager, phông chữ và màu sắc của riêng bạn, và bản sao .bak khi lưu.",
      fz_t: "Tệp nén gốc", fz_d: "ZIP (cả AES), 7z, tar, gz, bz2, xz và zst với lõi Rust: giải nén song song, tạo .zip và chặn đường dẫn bẫy (Zip Slip).",
      fv_t: "Kho riêng tư", fv_d: "Video được mã hóa thành .om4 sau một cử chỉ bí mật và mật khẩu của bạn, hình thu nhỏ lớn kèm chất lượng (4K, FHD), và chặn chụp màn hình.",
      f5_t: "Dịch ngược", f5_d: "Trình sửa DEX/Smali, trình dịch ngược JADX, trình sửa HEX với bộ kiểm tra dữ liệu, ARSC và AXML, Apktool và so sánh tệp.",
      f6_t: "Công cụ APK", f6_d: "Cài APK và split, AntiSplit, ký V1/V2/V3, tạo khóa, sửa nhanh tên, biểu tượng và gói. APK 1 GB mở ngay lập tức.",
      fs_t: "Cơ sở dữ liệu SQLite", fs_d: "Sửa ô của bất kỳ tệp .db nào, cả của ứng dụng khác khi có root: khi lưu vẫn giữ -wal, chủ sở hữu, quyền và ngữ cảnh SELinux.",
      f7_t: "Root và Shizuku, có lưới an toàn", f7_d: "Magisk, KernelSU, APatch và Shizuku. Bảo vệ Dead Man và DFRoot chặn việc xóa hàng loạt và ghi vào phân vùng trước khi chúng xảy ra.",
      fp_t: "Chạy có bảo vệ", fp_d: "Chạy tệp nhị phân và script dưới sự giám sát của om-sentinel trong một thư mục riêng và nhận đèn tín hiệu rõ ràng: mọi thứ ổn, cần chú ý hoặc đã chặn mối đe dọa.",
      fb_t: "Ứng dụng và bloatware", fb_d: "Tìm bloatware của hãng điện thoại bạn với danh sách UAD-ng và mức độ (khuyên dùng, nâng cao, chuyên gia, không an toàn), rồi gỡ bằng root hoặc Shizuku.",
      f9_t: "Ứng dụng đang chạy", f9_d: "RAM thực (PSS) của ứng dụng và script của bạn không cần root; có root thì thấy mọi tiến trình và thứ đang làm nóng máy: CPU, độ sáng, sạc pin và GPU.",
      f8_t: "Chế độ Ultra RAM", f8_d: "Cho điện thoại ít bộ nhớ: bộ nhớ đệm tối thiểu, không hiệu ứng, và hình thu nhỏ nhẹ được lưu đệm chỉ khi bạn muốn.",
      f2_t: "Terminal SSH và tệp trên VPS", f2_d: "SSH và Telnet với khóa, cùng tệp máy chủ qua SFTP trong cùng phiên: không cần đăng nhập lần hai, và tự khôi phục khi mất mạng.",
      f10_t: "Truy cập từ máy tính", f10_d: "Quản lý tệp trên điện thoại từ trình duyệt máy tính bằng một mã, hoặc chia sẻ qua FTP. Cả SMB, WebDAV và SFTP.",
      new_title: "Có gì mới", new_sub: "Những gì các bản mới nhất mang lại, đúng như trong ứng dụng.",
      n_vault: "Kho với hình thu nhỏ lớn và chất lượng", n_prun: "Chạy có bảo vệ: đã chặn mối đe dọa", n_bloat: "Bloatware kèm mức độ rủi ro",
      n_sqlite: "Trình xem và sửa SQLite", n_drawer: "Menu bên với biểu tượng 3D",
      zones_title: "Tham quan ứng dụng", zones_sub: "Vuốt để xem từng phần. Chạm vào ảnh chụp để xem cỡ lớn.",
      z_gallery: "Thư viện kèm độ phân giải", z_bookmarks: "Bảng dấu trang", z_drawer: "Menu bên", z_terminal: "Terminal",
      z_apk: "Thông tin APK", z_editor: "Trình soạn thảo mã", z_pdf: "Trình đọc PDF", z_running: "Ứng dụng đang chạy và nhiệt độ", z_settings: "Cài đặt",
      lang_title: "Bằng ngôn ngữ của bạn, thật sự",
      lang_sub: "Mỗi văn bản mới đều có đủ 7 ngôn ngữ cùng lúc, và một bài kiểm tra sẽ chặn bản phát hành nếu thiếu. Chọn một ngôn ngữ để xem ứng dụng:",
      s3: "Tìm kiếm cài đặt bằng mọi ngôn ngữ.",
      s7: "Cảnh báo, lỗi và thông báo cũng được dịch, không chỉ menu.",
      dl_title: "Tải về và cài đặt",
      d1: "Mở trang bản phát hành mới nhất và tải <b>OpenManager-…-release.apk</b>.",
      d2: "Cài đặt (cho phép cài từ trình duyệt nếu Android hỏi).",
      d3: "Các phiên bản tiếp theo được đề xuất ngay trong ứng dụng: Cài đặt → Kiểm tra cập nhật.",
      build_title: "Biên dịch từ mã nguồn",
      nav_video: "Video", video_title: "Xem ứng dụng hoạt động", video_sub: "Một phút với hai ngăn, chỉnh sửa APK, root an toàn, terminal và kho .om4 (video tiếng Anh).", video_play: "Phát video", v_wide: "Ngang", v_tall: "Dọc", video_dl: "Tải MP4",
      foot: "OpenManager là phần mềm tự do (GPLv3). Không thu thập bất kỳ dữ liệu nào."
    }
  };

  // Segmented pickers: the pill follows the selected button (set before any language change,
  // which changes the widths, re-measures it).
  const segs = [...document.querySelectorAll(".seg")];
  function placePill(seg) {
    const sel = seg.querySelector('[aria-selected="true"]');
    const pill = seg.querySelector(".pill");
    if (!sel || !pill) return;
    seg.style.setProperty("--x", sel.offsetLeft + "px");
    seg.style.setProperty("--w", sel.offsetWidth + "px");
  }
  const placeAll = () => segs.forEach(placePill);

  const nodes = [...document.querySelectorAll("[data-i18n]")];
  const spanish = new Map(nodes.map((n) => [n, n.innerHTML]));
  // Accessible names (icon-only buttons) translate too.
  const labelled = [...document.querySelectorAll("[data-i18n-label]")];
  const spanishLabels = new Map(labelled.map((n) => [n, n.getAttribute("aria-label")]));
  const flags = {
    es: "#flag-mx", en: "#flag-us", zh: "#flag-cn", ru: "#flag-ru", pt: "#flag-br", id: "#flag-id", vi: "#flag-vn",
    fr: "#flag-fr", de: "#flag-de", it: "#flag-it", ja: "#flag-jp", ko: "#flag-kr", tr: "#flag-tr", pl: "#flag-pl", uk: "#flag-ua", ar: "#flag-ar"
  };
  // Languages of the site only (the app has the 7 above): loaded from i18n/<code>.json when chosen.
  const remote = new Set(["fr", "de", "it", "ja", "ko", "tr", "pl", "uk", "ar"]);
  const rtl = new Set(["ar"]);
  // The page's language codes (html lang, and the app screenshots' tabs).
  const htmlLang = { zh: "zh-CN", pt: "pt-BR" };
  const langBtn = document.getElementById("langBtn");
  const langMenu = document.getElementById("langMenu");
  const langItems = [...langMenu.querySelectorAll("[data-lang]")];

  // Promo video: Spanish for Spanish, English for every other language; portrait on a phone held
  // upright. Only the poster loads with the page (set once the language is known, so a single one
  // is fetched): the player is made on the first tap.
  const vid = document.getElementById("vid");
  const vidImg = vid.querySelector("img");
  const vidPlay = vid.querySelector(".play");
  const vidSeg = document.getElementById("vidFmt");
  const vidDl = document.getElementById("vidDl");
  let vidLang = "es";
  let vidFmt = matchMedia("(max-width: 600px) and (orientation: portrait)").matches ? "9x16" : "16x9";
  function showVideo() {
    const name = vidLang + "-" + vidFmt;
    const tall = vidFmt === "9x16";
    const player = vid.querySelector("video");
    if (player) {
      player.pause();
      player.removeAttribute("src");
      player.load();
      player.remove();
    }
    vid.classList.toggle("tall", tall);
    vidImg.width = tall ? 540 : 1280;
    vidImg.height = tall ? 960 : 720;
    vidImg.src = "video/poster-" + name + ".webp";
    vidImg.hidden = false;
    vidPlay.hidden = false;
    vidDl.href = "video/OpenManager-promo-" + name + ".mp4";
    for (const b of vidSeg.querySelectorAll("[data-fmt]")) b.setAttribute("aria-selected", String(b.dataset.fmt === vidFmt));
    placePill(vidSeg);
  }
  function videoLang(lang) {
    const l = lang === "es" ? "es" : "en";
    if (l === vidLang) return;
    vidLang = l;
    showVideo();
  }
  vidPlay.addEventListener("click", () => {
    const player = document.createElement("video");
    player.src = vidDl.href;
    player.poster = vidImg.src;
    player.controls = true;
    player.playsInline = true;
    player.preload = "auto";
    vid.append(player);
    vidImg.hidden = true;
    vidPlay.hidden = true;
    player.play().catch(() => {});
    player.focus();
  });
  vidSeg.addEventListener("click", (e) => {
    const b = e.target.closest("[data-fmt]");
    if (!b || b.dataset.fmt === vidFmt) return;
    vidFmt = b.dataset.fmt;
    showVideo();
  });
  vidSeg.addEventListener("keydown", (e) => {
    if (e.key !== "ArrowRight" && e.key !== "ArrowLeft") return;
    const b = [...vidSeg.querySelectorAll("[data-fmt]")].find((x) => x.dataset.fmt !== vidFmt);
    e.preventDefault();
    b.focus();
    b.click();
  });
  let wanted = null;
  function setLang(lang) {
    wanted = lang;
    if (remote.has(lang) && !i18n[lang]) {
      fetch("i18n/" + lang + ".json?v=2")
        .then((r) => (r.ok ? r.json() : Promise.reject(r.status)))
        .then((d) => { i18n[lang] = d; if (wanted === lang) setLang(lang); })
        .catch(() => { if (wanted === lang) setLang("en"); });
      return;
    }
    const dict = i18n[lang];
    for (const n of nodes) {
      const key = n.dataset.i18n;
      n.innerHTML = dict && dict[key] ? dict[key] : spanish.get(n);
    }
    for (const n of labelled) {
      const key = n.dataset.i18nLabel;
      const text = dict && dict[key] ? dict[key] : spanishLabels.get(n);
      n.setAttribute("aria-label", text);
      if (n.hasAttribute("title")) n.title = text;
    }
    html.lang = htmlLang[lang] || lang;
    html.dir = rtl.has(lang) ? "rtl" : "ltr";
    langBtn.querySelector(".flag use").setAttribute("href", flags[lang] || flags.es);
    for (const item of langItems) item.setAttribute("aria-checked", String(item.dataset.lang === lang));
    videoLang(lang);
    placeAll();
    try { localStorage.setItem("om_lang", lang); } catch (_) {}
  }
  let lang = null;
  // A link can name the language: ?lang=fr.
  try { lang = new URLSearchParams(location.search).get("lang"); } catch (_) {}
  if (!lang || !flags[lang]) try { lang = localStorage.getItem("om_lang"); } catch (_) {}
  if (!lang) {
    const nav = (navigator.language || "es").toLowerCase();
    const base = nav.split("-")[0];
    // Android's old code for Indonesian is "in".
    lang = base === "in" ? "id" : (i18n[base] || remote.has(base) || base === "es") ? base : "en";
  }
  if (!flags[lang]) lang = "en";
  vidLang = lang === "es" ? "es" : "en";
  showVideo();
  if (lang !== "es") setLang(lang);

  // Language menu: flag button, fades in; closes on a choice, outside tap or Escape; arrows move.
  const langOpen = () => langMenu.classList.contains("open");
  function openLang(open) {
    langMenu.classList.toggle("open", open);
    langBtn.setAttribute("aria-expanded", String(open));
    for (const i of langItems) i.tabIndex = open ? 0 : -1;
    if (open) (langItems.find((i) => i.getAttribute("aria-checked") === "true") || langItems[0]).focus();
  }
  langBtn.addEventListener("click", () => openLang(!langOpen()));
  langMenu.addEventListener("click", (e) => {
    const item = e.target.closest("[data-lang]");
    if (!item) return;
    setLang(item.dataset.lang);
    openLang(false);
    langBtn.focus();
  });
  langMenu.addEventListener("keydown", (e) => {
    const i = langItems.indexOf(document.activeElement);
    // Two columns: up and down move by a row, left and right by one (mirrored right to left).
    const step = { ArrowDown: 2, ArrowUp: -2, ArrowRight: 1, ArrowLeft: -1 }[e.key];
    if (step) {
      e.preventDefault();
      const n = langItems.length;
      const by = html.dir === "rtl" && Math.abs(step) === 1 ? -step : step;
      langItems[(i + by + n) % n].focus();
    }
  });

  // Mobile menu: the hamburger turns into an X and the links slide down.
  const menu = document.getElementById("menu");
  const links = document.getElementById("links");
  function openMenu(open) {
    links.classList.toggle("open", open);
    menu.setAttribute("aria-expanded", String(open));
  }
  menu.addEventListener("click", () => openMenu(!links.classList.contains("open")));
  links.addEventListener("click", (e) => { if (e.target.closest("a")) openMenu(false); });

  document.addEventListener("click", (e) => {
    if (langOpen() && !e.target.closest(".langpick")) openLang(false);
    if (links.classList.contains("open") && !e.target.closest(".nav")) openMenu(false);
  });
  document.addEventListener("keydown", (e) => {
    if (e.key !== "Escape") return;
    if (langOpen()) { openLang(false); langBtn.focus(); }
    if (links.classList.contains("open")) { openMenu(false); menu.focus(); }
  });

  // Swap a phone screenshot without a blank or a stutter: load and decode the new one first,
  // fade it in over the old one, then put it in place.
  function swapShot(img, src) {
    if (img.getAttribute("src") === src) return;
    const token = (img._swap = (img._swap || 0) + 1);
    const next = new Image();
    next.src = src;
    (next.decode ? next.decode() : Promise.resolve()).catch(() => {}).then(() => {
      if (img._swap !== token) return;
      if (reduceMotion) { img.src = src; return; }
      for (const old of img.parentNode.querySelectorAll(".shot-top")) old.remove();
      next.className = "shot-top";
      next.alt = "";
      img.parentNode.appendChild(next);
      void next.offsetWidth;
      next.classList.add("on");
      setTimeout(() => {
        if (img._swap !== token) return;
        img.src = src;
        const done = () => { if (img._swap === token) next.remove(); };
        (img.decode ? img.decode() : Promise.resolve()).then(done, done);
      }, 170);
    });
  }
  // Screenshots behind a picker are fetched when it comes near, so a tap shows them at once.
  const prefetched = new Set();
  function prefetch(group) {
    for (const b of group.querySelectorAll("[data-src]")) {
      if (prefetched.has(b.dataset.src)) continue;
      prefetched.add(b.dataset.src);
      new Image().src = b.dataset.src;
    }
  }

  // Pickers (segments and Material 3 swatches) that share a target act as one group.
  const pickers = [...document.querySelectorAll("[data-target]")];
  for (const group of pickers) {
    group.addEventListener("click", (e) => {
      const button = e.target.closest("button[data-src]");
      if (!button) return;
      const target = group.dataset.target;
      swapShot(document.getElementById(target), button.dataset.src);
      for (const g of pickers) {
        if (g.dataset.target !== target) continue;
        for (const b of g.querySelectorAll("button[data-src]")) b.setAttribute("aria-selected", String(b === button));
        if (g.classList.contains("seg")) placePill(g);
      }
      if (group.classList.contains("seg")) button.scrollIntoView({ block: "nearest", inline: "nearest", behavior: reduceMotion ? "auto" : "smooth" });
    });
    // Arrow keys move between the choices of a picker.
    group.addEventListener("keydown", (e) => {
      if (e.key !== "ArrowRight" && e.key !== "ArrowLeft") return;
      const buttons = [...group.querySelectorAll("button[data-src]")];
      const i = buttons.indexOf(document.activeElement);
      if (i < 0) return;
      e.preventDefault();
      const n = buttons.length;
      const b = buttons[(i + (e.key === "ArrowRight" ? 1 : n - 1)) % n];
      b.focus();
      b.click();
    });
    group.addEventListener("pointerenter", () => prefetch(group), { once: true });
    group.addEventListener("focusin", () => prefetch(group), { once: true });
  }

  // The app screenshot in the Languages section follows the page's language (without scrolling).
  const langBar = document.querySelector(".langbar");
  function showAppIn(code) {
    const button = langBar && langBar.querySelector(`button[lang="${code}"]`);
    if (!button || button.getAttribute("aria-selected") === "true") return;
    swapShot(document.getElementById(langBar.dataset.target), button.dataset.src);
    for (const b of langBar.querySelectorAll("button[data-src]")) b.setAttribute("aria-selected", String(b === button));
    placePill(langBar);
  }
  showAppIn(html.lang);
  langMenu.addEventListener("click", () => showAppIn(html.lang));

  // The pill is placed without animating the first time, then it slides.
  placeAll();
  requestAnimationFrame(() => segs.forEach((s) => s.classList.add("ready")));
  if (window.ResizeObserver) {
    const ro = new ResizeObserver(placeAll);
    segs.forEach((s) => ro.observe(s));
  } else {
    window.addEventListener("resize", placeAll);
  }
  if (document.fonts && document.fonts.ready) document.fonts.ready.then(placeAll);

  // Reveal below the fold: what is on screen at load is never hidden (no flash, no LCP cost).
  const reveal = [...document.querySelectorAll(".rv")];
  if ("IntersectionObserver" in window && !reduceMotion) {
    const io = new IntersectionObserver((entries) => {
      for (const entry of entries) {
        if (!entry.isIntersecting) continue;
        entry.target.classList.add("in");
        io.unobserve(entry.target);
      }
    }, { rootMargin: "0px 0px -8% 0px" });
    // Cards and strip screenshots of one row come in one after another (40 ms apart).
    for (const parent of new Set(reveal.map((n) => n.parentNode))) {
      let i = 0;
      for (const n of parent.children) if (n.classList.contains("rv")) n.style.setProperty("--d", Math.min(i++ % 4, 3) * 40 + "ms");
    }
    for (const n of reveal) {
      if (n.getBoundingClientRect().top < window.innerHeight) n.classList.add("in");
      else io.observe(n);
    }
    // Fetch the pickers' screenshots when their section comes near.
    const near = new IntersectionObserver((entries) => {
      for (const entry of entries) {
        if (!entry.isIntersecting) continue;
        prefetch(entry.target);
        near.unobserve(entry.target);
      }
    }, { rootMargin: "200px 0px" });
    pickers.forEach((p) => near.observe(p));
  } else {
    reveal.forEach((n) => n.classList.add("in"));
  }

  // Arrows for the screenshot strips on computers (shown only with a mouse).
  for (const ctl of document.querySelectorAll(".strip-ctl")) {
    const strip = document.getElementById(ctl.dataset.strip);
    ctl.addEventListener("click", (e) => {
      const b = e.target.closest("button[data-dir]");
      if (!b || !strip) return;
      // Right to left, "next" is further left.
      const dir = Number(b.dataset.dir) * (getComputedStyle(strip).direction === "rtl" ? -1 : 1);
      strip.scrollBy({ left: dir * strip.clientWidth * 0.8, behavior: reduceMotion ? "auto" : "smooth" });
    });
  }

  // Tap a screenshot to see it large.
  const viewer = document.getElementById("viewer");
  if (viewer && viewer.showModal) {
    const big = viewer.querySelector("img");
    document.addEventListener("click", (e) => {
      const img = e.target.closest(".strip img, .phone img");
      if (!img) return;
      big.src = img.currentSrc || img.src;
      big.alt = img.alt;
      viewer.showModal();
    });
    viewer.addEventListener("click", () => viewer.close());
  }

  // Latest version and APK size: the deploy writes them into the page; a newer release published
  // since then is picked up from the GitHub API (cached for an hour), never an older cached one.
  const ver = document.getElementById("ver");
  const apkSize = document.getElementById("apkSize");
  const parts = (v) => v.replace(/^v/i, "").split(".").map((n) => parseInt(n, 10) || 0);
  const newer = (a, b) => {
    const x = parts(a), y = parts(b);
    for (let i = 0; i < Math.max(x.length, y.length); i++) if ((x[i] || 0) !== (y[i] || 0)) return (x[i] || 0) > (y[i] || 0);
    return false;
  };
  const showRelease = (r) => {
    if (!r || !r.v || !newer(r.v, ver.textContent)) return;
    ver.textContent = r.v;
    if (r.mb && apkSize) apkSize.textContent = "~" + r.mb + " MB";
  };
  try {
    const cached = JSON.parse(localStorage.getItem("om_release") || "null");
    if (cached && Date.now() - cached.t < 3600000) {
      showRelease(cached);
    } else {
      fetch("https://api.github.com/repos/uamo11/OpenManager/releases/latest")
        .then((r) => (r.ok ? r.json() : null))
        .then((j) => {
          if (!j || !j.tag_name) return;
          const apk = (j.assets || []).find((a) => /-release\.apk$/i.test(a.name));
          const r = { v: j.tag_name, mb: apk ? Math.round(apk.size / 1e6) : 0, t: Date.now() };
          localStorage.setItem("om_release", JSON.stringify(r));
          showRelease(r);
        })
        .catch(() => {});
    }
  } catch (_) {}
})();
