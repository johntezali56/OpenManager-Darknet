# OpenManager v3.6.22: Motor nativo Python 3 integrado (`om-py` / PocketPy v2.2.1, ~470 KB, sin root ni Termux)

### 🐍 Python 3 nativo ultrarrápido sin instalar nada externo
- Integrado **`libom_py.so`** (`PocketPy v2.2.1`, C11 puro, licencia MIT, **~472 KB** por arquitectura sin dependencias externas, alineado a **16 KB** para Android 15+ y compatible con **W^X / SELinux** en Android 10–16).
- Enlazado automáticamente como `om-py`, `python3` y `python` al final del `PATH` de la terminal:
  - Si tienes un `python3` real (sistema o Termux), **siempre tiene prioridad**.
  - En cualquier Android sin Termux ni root, ejecutar un `.py` desde el plugin **Python Runner (`v1.2.0`)** o desde la terminal (`python3 hello.py`, `om-py -c "..."`, REPL interactivo) funciona al instante (**~10–15 ms** de arranque).
- Incluye `sys` (con `sys.argv[0]` compatible con CPython), `os`, `math`, `json`, `time`, `random`, `collections`, `functools`, `io`, `base64`, `datetime`, clases, *f-strings* y *list comprehensions*.
- El plugin **`Python Runner v1.2.0`** añade selector de motor (`auto` / `embedded` / `system`) y el nuevo icono oficial sin fondo (y **`Text Translator v1.2.0`** su nuevo icono limpio `A/文` sin fondo).

# OpenManager v3.6.21: Tienda de plugins renovada (iconos, categorías, ajustes y vista de detalle), Python Runner v1.1.0 y pulido de `.omtheme`

### 🛍️ Tienda de plugins y temas renovada
- **Cuadrado de icono** (`52–54 dp`) en cada tarjeta de **Tienda** e **Instalados** (icono local o remoto con caché acotada `OmMediaCache` por HTTPS con protección SSRF).
- **Chips de categoría** en la Tienda (`Todos`, `Plugins`, `Themes` y categorías dinámicas como `Scripting`, `Editor`).
- **Botón de ajustes (⚙)** junto a Instalar/Reinstalar/Interruptor para plugins que declaren `settings` (`string`, `bool`, `select`, `int`), guardados en `index.json` y sustituidos de forma segura con comillas POSIX `{setting.<clave>}`.
- **Vista de detalle al tocar el nombre o icono:** metadatos, permisos, SHA-256 y galería de **capturas de pantalla** con vista a pantalla completa.

### 🐍 Fix de Python Runner (`v1.1.0`)
- Diagnóstico claro cuando `python3` no está en el shell del sistema Android (con soporte para ruta personalizada `python_bin`, salida sin buffer `unbuffered`, ejecución opcional con root para Termux `use_root`, y detección automática de `python3`, `python`, `$PREFIX/bin/python3` y `/data/data/com.termux/files/usr/bin/python3` ajustando `LD_LIBRARY_PATH`).
- Tanto el toque normal como el menú de pulsación larga (`MtFileMenuHelper`) respetan los ajustes guardados del plugin.

### 🎨 Temas `.omtheme` completos y restauración limpia
- Los **17 iconos** personalizables se aplican ahora también a los botones `toolbar_menu` y `toolbar_more` del explorador.
- Al cambiar o desactivar un tema, tanto el explorador como la terminal restauran los iconos y tintes vectoriales originales según el estilo de iconos activo (corregido también que abrir una sesión de terminal pisara los iconos de detener y auditar).
- Actualización en vivo en el explorador aunque dos temas compartan colores y solo cambien sus iconos.

### 🧩 Plugins `.omplugin` en pulsación larga y traductor mejorado
- El menú de pulsación larga (`MtFileMenuHelper`) muestra las acciones de terminal de los plugins activos (p. ej. **Run Python · Python Runner** sobre `.py`).
- El diálogo de traducción por plugin en el editor de texto se abre al instante con selector de **11 idiomas** (`OmTranslateLanguages`), recuerda el último elegido y reutiliza en memoria los idiomas ya traducidos sin repetir llamadas de red.
- Nuevas pruebas unitarias para el esquema real `registry.json` v1, cambios de tema, tamaño de iconos y selección de idioma.

# OpenManager v3.6.20: Tienda de plugins `.omplugin` y temas `.omtheme`, barra inferior del menú lateral fija y repo oficial en GitHub

### 🧩 Plugins `.omplugin` y temas `.omtheme` (seguros y en < 0,1 s)
- Nuevo ecosistema declarativo de extensiones sin código DEX/SO arbitrario ni reflexión:
  - **`.omplugin`**: añade acciones para archivos (ej. **Ejecutar Python** al tocar un `.py`, lanzando la terminal con ruta escapada con comillas simples POSIX) y acciones de selección en el editor de texto (ej. **Traducir (Plugin)** vía HTTPS con SSRF guard y timeout acotado).
  - **`.omtheme`**: sobrescribe la paleta completa (`OpenManagerPalette`) y hasta **17 iconos personalizados PNG/WebP** (incluyendo **`terminal_send`** en la barra de composición de la terminal, barra superior/inferior de la terminal, menú lateral, barra superior y barra inferior) desde un `LruCache` en memoria.
- **Tienda integrada (`Plugins y Temas`)** accesible desde el menú lateral: pestañas **Instalados**, **Tienda** y **Repos**, importación local tocando cualquier `.omplugin`/`.omtheme`, vista previa de permisos antes de instalar, verificación **SHA-256** en tiempo constante y soporte para múltiples repositorios de GitHub (`registry.json` con varios plugins/temas por repo).
- **Repositorio oficial preconfigurado:** `https://github.com/uamo11/OpenManager-Plugins` con:
  - `run-python-1.0.0.omplugin`
  - `text-translator-1.0.0.omplugin`
  - `cyber-emerald-1.0.0.omtheme` (con 17 iconos PNG 96×96 propios, incluyendo `terminal_send`).
- **Seguridad reforzada (`OmPackageSecurity`):** lectura directa del directorio central del ZIP (bloquea zip-slip, enlaces simbólicos, bombas de compresión > 50×, nombres duplicados y cabeceras contradictorias), comprobación SSRF IPv4/IPv6 y escapado estricto POSIX.

### 📌 Menú lateral
- La barra inferior (**Acerca de** / **Salir**) queda ahora **siempre fijada al borde inferior** de la pantalla independientemente de cuántos marcadores o secciones haya (eliminado `drawerBottomSpace` / `fitDrawerContent()`), respetando el inset de la barra de navegación.

# OpenManager v3.6.19: Ajustes de terminal en tema claro, reproductor de audio, barra de desplazamiento en ARSC y respaldo para APKs en Segundo Espacio

### 🎨 Ajustes de terminal legibles en modo claro, oscuro y AMOLED
- Las tarjetas, divisores y encabezados del diálogo **Ajustes de terminal** ahora siguen la paleta activa de la app (`OpenManagerPalette`). Se corrige el texto negro ilegible sobre tarjetas oscuras en modo claro.
- Mejor contraste para el estado del paquete de expansión en modo claro.

### 🎧 Reproductor de audio
- Los botones **Repetir** y **Aleatorio** ya no se recortan en pantallas o diálogos estrechos (los espaciadores fijos pasan a ser flexibles).
- Mayor contraste cuando están inactivos (`#666666 → #C8C8C8`).

### 🌐 Traductor de `resources.arsc`
- Añadida barra de desplazamiento rápido arrastrable (`ThemedFastScroller`) para moverse al instante entre miles de cadenas.

### 📱 APKs de Segundo Espacio
- Respaldo automático a copia temporal con root cuando el montaje FUSE/Segundo Espacio indica `canRead() == true` pero bloquea el análisis directo (`getPackageArchiveInfo` devuelve `null`), tanto en iconos de lista (serializados y cacheados en disco) como en diálogos de APK.
- La copia temporal se marca como solo lectura (`setReadOnly()`) antes de abrirla en Android 14+/HyperOS y registra avisos claros en `logcat` (`OMApkIcon`) si falla.

# OpenManager v3.6.18: Búsquedas DEX ultrarrápidas con cadenas gigantes, archivos con «:», notificaciones más ligeras y APKs en Segundo Espacio

### 🧩 Editor DEX ágil incluso con cadenas y búsquedas de megabytes
- Buscar una consulta de `200.000` caracteres entre `150.000` cadenas baja de `24,4 s` a `0,34 s` (~72× más rápido).
- La búsqueda profunda sobre una cadena de `1 MB` usada 60 veces baja de `4,7 s` a `0,23 s` (~20× más rápido); «Buscar usos» pasa de `429 ms` a `49 ms` (~8,8× más rápido).
- Las búsquedas en cirílico ya no generan basura por comparación (`4,9 MB → 0 MB`).
- Las filas de la lista limitan su vista previa a `512` caracteres (en vez de pintar cadenas enteras de megabytes), la cancelación se comprueba por caracteres leídos, reemplazar cadenas de más de `64 K` muestra un campo vacío con vista previa, y copiar más de `400.000` caracteres avisa en lugar de arriesgar un error del portapapeles.

### 📦 Extracción más fiable con «:» y notificaciones más ligeras
- En `om-extract` (Rust), los nombres con `:` (como `notes:2026.txt` o `a:b.txt`, que antes se confundía con una unidad de Windows) se conservan intactos si el almacenamiento los admite, y si FUSE los rechaza (`EPERM`/`EINVAL`) pasan a `：` (ancho completo) para no abortar la extracción ni chocar con `_`. También cubre `" * < > ? |`.
- En operaciones de archivos (copiar, mover, borrar, extraer), el escaneo respetará siempre el límite temporal de `500 ms` en lugar de publicar una notificación cada `100` archivos (~1.000 envíos IPC menos en carpetas de 100.000 archivos).

### 📱 APKs de Segundo Espacio y Comparar en pantallas estrechas
- El diálogo de apertura de APK (`OpenApkDialogFragment`) y la pestaña de información APK (`ApkInfoLiveData`) leen ahora nombre, icono y detalles de APKs que solo puede abrir root (como `/storage/emulated/10/`) usando copia temporal segura (tope `256 MB`, limpieza automática).
- En español, el título de la barra de Comparar pasa de «Comparar archivos» a «Comparar» para que no se recorte en pantallas de `720 px`.

# OpenManager v3.6.17: Índice DEX compacto, extracción de PDF mucho más rápida, mejoras en vídeo y Comparar en pulsación larga

### 📄 PDF: lectura de arrays `/Contents` indirectos y extracción hasta 5,8× más ligera
- Los PDF de Skia/Chrome cuyo `/Contents` (o `/Kids`) apunta a un objeto indirecto que contiene un array de flujos (`[n 0 R ...]`) devolvían texto vacío en todas las páginas. Ahora se leen enteros: en un libro real de 717 páginas (`Skia/PDF m159`), 716 de 717 páginas coinciden exactamente con `pdftotext -raw` (1,49 M caracteres, 0 páginas vacías).
- Eliminado el coste de `toFloatOrNull()` (regex por cada palabra del PDF):
  - CPU de extracción en caliente (717 págs): de `1.213–1.328 ms` a `510–539 ms`.
  - Memoria asignada al extraer: de `914 MB` a `157 MB` (**5,8× menos basura**).
  - Parseo de un PDF escaneado de 40 MB: de `244–249 ms` a `56–91 ms`.

### 🧩 Editor DEX mucho más ligero y rápido al buscar
- Nuevo índice compacto (`DexIndex`) que guarda cada cadena una sola vez y los miembros por índice numérico en lugar de listas de nombres por clase. Medido con 5 DEX sintéticos (`50.000` clases, `100.000` cadenas):
  - Memoria retenida: de `75 MB` a `19–21 MB` (**~3,8× menos**).
  - Objetos retenidos: de `2,32 M` a `0,48 M` (**~4,8× menos**).
  - Heap mínimo para cargar: de `80 MB` a `32 MB`.
  - Búsqueda de clases/miembros (ahora asíncrona fuera del hilo principal): de `138–185 ms` a `16–39 ms`, y asignaciones de `11 MB` a `0–0,12 MB`.

### 🎬 Reproductor de vídeo más cómodo
- Deslizar horizontalmente para avanzar o retroceder ya no hace reaparecer la barra de controles ni tapa el indicador de tiempo con los botones centrales. Tocar la pantalla sigue alternando los controles como siempre.
- Nueva opción **Eliminar** (con confirmación mostrando el nombre del archivo) en el menú `⋮` del reproductor, junto a Estadísticas y Abrir ubicación. Al borrar pasa al siguiente vídeo (o al anterior si era el último, o cierra si era el único). Funciona también en la Bóveda (borrado directo y diálogo protegido contra capturas) y se oculta en comprimidos, solo lectura o URIs externos.

### 📁 Iconos de APK en Segundo Espacio y «Comparar» más accesible (#26)
- Los APK que solo puede leer root (por ejemplo, en el Segundo Espacio `/storage/emulated/10/`) muestran ahora su icono real: se copian temporalmente uno a uno (tope de `256 MB`) para extraerlo y guardarlo en caché.
- Al seleccionar **exactamente 2 archivos** y mantener pulsado, el menú de pulsación larga incluye ahora el botón **Comparar** directamente (además de seguir en Selección → `⋮` → Comparar).

# OpenManager v3.6.16: SFTP y SSH más rápidos y eficientes, terminal fluida bajo ráfagas, y cálculo de carpetas en paralelo

### ⚡ SFTP y SSH más eficientes y con menos consumo
- **Ventana SFTP adaptativa:** antes se enviaban siempre 32 peticiones a la vez. Ahora el controlador mide el RTT (RFC 6298) y el ancho de banda real para ajustar las peticiones en vuelo:
  - En archivos pequeños (16 KiB con 180 ms de latencia) pasa de 64 peticiones a 9.
  - En enlaces WAN de 180 ms la lectura sube de 5,70 a 10,20 MB/s y la escritura de 5,41 a 10,04 MB/s (menos tiempo con la radio encendida).
  - Bajo *bufferbloat* el RTT medio cae de 937,9 a 133,5 ms manteniendo el mismo rendimiento; con servidores que limitan a 16 KiB la lectura pasa de 2,84 a 8,52 MB/s.
- **Cifrados AEAD primero:** SSH prioriza `chacha20-poly1305` y AES-GCM (más rápidos y seguros en móviles; 66–84 MB/s frente a 55 MB/s de `aes128-ctr + hmac-sha1`), manteniendo los cifrados heredados al final por compatibilidad.
- **Reconexión con espera aleatoria (*decorrelated jitter*):** evita tormentas de reconexión al volver la red (retraso medio de 4064 a 2659 ms; con 16 pestañas a la vez, como mucho 5 reintentan en los mismos 100 ms).
- **Eco local y reloj de ejecución:** se corrige el truncado del estimador de RTT en el eco local (25 ms reales ya no se quedaban en 18 ms) y el contador de la barra de la terminal se alinea al segundo exacto (de 41 segundos saltados en 3600 ticks a 0).

### 🖥️ Terminal más fluida bajo ráfagas y caché de glifos
- La salida masiva se procesa en cortes de hasta `4 ms` (`8 KiB`) por mensaje para que la interfaz siga respondiendo al tacto; el p99 de bloqueo baja de 11,1 a 5,8 ms en CJK, de 3,1 a 2,3 ms en Braille y de 4,0 a 3,1 ms en ANSI.
- El renderizador usa una tabla de 4096 ranuras con hash de Fibonacci y direccionamiento abierto (vacía al 50% de carga), elimina todas las divisiones en coma flotante por celda y omite los espacios vacíos al final de cada racha (hasta un 71% menos de caracteres enviados al motor de texto).

### 📁 Carpetas más rápidas y mejoras de interfaz
- **Cálculo de tamaño de carpetas en paralelo (#24):** en carpetas planas grandes (p. ej. fotos o cachés con miles de archivos), el caminante nativo en Rust reparte ahora las llamadas `fstatat` en lotes entre varios hilos en lugar de hacerlas una a una en un solo hilo, usa `fstatat` también para enlaces simbólicos y evita despertares innecesarios de hilos. Además, la pestaña Básica de Propiedades ya no bloquea el hilo nativo al refrescar el progreso.
- **Indicador de cálculo en Propiedades (#23):** un punto rojo indica que se está calculando el tamaño de la carpeta y cambia a verde al terminar. (El renombrado por lotes de archivos y carpetas ya está disponible en Selección → ⋮ → «Renombrar por lotes».)
- **Tirador para redimensionar paneles opcional:** ahora viene desactivado por defecto para dejar ambos paneles iguales; se puede activar en **Preferencias → Apariencia → Tirador para redimensionar paneles**.
- **Carpeta vacía más limpia:** se quitó el icono gigante de 240 dp sobre «Sin archivos».

# OpenManager v3.6.15: Una terminal más rápida y estable, tamaños en unidades de 1024 y escribir sobre la lista para filtrar

### ⚡ Terminal más rápida
- Procesar la salida de un comando es mucho más rápido. En una prueba con 60000 líneas (medida en un PC, no en el teléfono), el texto chino tarda 19 veces menos, los acentos combinados 5 veces menos, el dibujo de cajas 3 veces menos y el texto ASCII la mitad.
- El ancho de cada carácter (chino, japonés, coreano, emoji, acentos, dibujo de cajas) sale ahora de una tabla en lugar de dos búsquedas por carácter. La terminal lo consulta por cada carácter que recibe y por cada celda que pinta.
- Las líneas con caracteres anchos o combinados ya no se recorren desde el principio por cada celda que se escribe en ellas.
- Una línea de ideogramas, kana o hangul, de dibujo de cajas o de Braille (las gráficas de `btop` y similares) se pinta de una vez y no carácter a carácter. El ancho de los caracteres que no son ASCII se recuerda entre fotogramas.
- Abrir una pestaña nueva ya no consulta el root en el hilo principal. Con `su` instalado pero sin conceder, la pestaña se quedaba esperando al aviso de root.
- Volver a la terminal ya no vuelve a medir la fuente.

### 🛡️ Terminal más estable
- Se corrigen secuencias que cerraban la app:
  - restablecer un color con una palabra o con un número fuera de la tabla (`\e]104;x\a`);
  - cambiar los atributos de un área con el modo origen y márgenes;
  - un carácter ancho a la derecha del margen derecho;
  - una imagen sixel con un tamaño inventado en la cabecera, que pedía gigabytes de memoria.
- Si una secuencia falla, la terminal se salta solo ese byte y sigue mostrando el resto de la salida, en lugar de cerrar la app.
- Al agrandar una imagen sixel se reservaba cuatro veces la memoria necesaria.

### 📏 Tamaños en unidades de 1024 en toda la app (#20)
- Propiedades decía 1,07 GB de un archivo que la lista mostraba como 1,00 GB: Android cuenta en unidades de 1000 y la lista en unidades de 1024. Ahora toda la app usa 1024: Propiedades, menús, operaciones, apps, bóveda y visores. Propiedades añade además los bytes exactos, por ejemplo «1.00 MB (1048576 B)».
- Con varios archivos seleccionados, el menú de pulsación larga cuenta las carpetas aparte («12 MB + 2 carpetas»), como la barra de selección, en vez de sumar el tamaño de su entrada.

### ⌨️ Teclado físico, búsqueda y panel activo (#21)
- Escribir con un teclado sobre la lista abre el filtro rápido con esas letras y filtra al instante, como en MT Manager. La tecla «/» abre el filtro vacío.
- «Saltar a ruta» y «Buscar archivos» se abren con el teclado ya visible, e Intro confirma (antes pasaba al campo siguiente). En «Saltar a ruta» basta con escribir el nombre de una carpeta de la actual y pulsar Intro.
- En los diálogos de nombre (crear, renombrar), de contraseña de un archivo comprimido y en el campo de crear archivo, soltar Intro ya no mueve el foco a otro campo.
- Nuevo ajuste en Apariencia: «Línea bajo el panel activo». Muestra una línea del color del tema en el borde inferior del panel activo, para ver de un vistazo sobre cuál actúa la barra inferior. Viene desactivado.

### 🧩 Apps editadas que vuelven a abrir en Android 10 y anteriores
- Las apps a las que se quitaban o añadían Toasts y diálogos, o cuyo DEX se editaba (cadenas, clases, paquetes, Smali), dejaban de abrir en Android 10 y anteriores: el DEX se guardaba siempre en el formato 040, que solo aceptan Android 11 y posteriores («Dex version 040 is not supported»). Ahora cada DEX conserva su formato original (035, 037, 038 o 039) y solo pasa a uno más nuevo si el código añadido usa una instrucción que el original no tiene.

### 🔀 Copiar, editar y borrar cambios al comparar archivos (#22)
- En «Comparar», tocar un cambio abre sus acciones, como en MT Manager: copiar izquierda → derecha o derecha → izquierda, borrar las líneas de un lado, editarlas en un diálogo o copiarlas al portapapeles.
- Los botones Deshacer y Guardar de la barra escriben solo el archivo cambiado. El nombre de un archivo sin guardar lleva un asterisco, y salir con cambios pregunta si guardarlos.
- Las líneas que no se tocan se escriben igual, byte a byte: se respetan CRLF/LF, también mezclados, y la falta de salto final.
- Un archivo de solo lectura (dentro de un comprimido, por ejemplo) o que no es UTF-8 solo deja copiar sus líneas, nunca reescribirlo.

### 🌙 Tema de lectura en páginas HTML y MHTML
- El visor de páginas web tiene ⋮ → «Tema de lectura»: Original, Día, Sepia, Noche y AMOLED. Colorea el fondo, el texto, los títulos, los enlaces, las tablas, los bordes y el código. Las imágenes, los SVG y los vídeos no se invierten.
- La elección se guarda para todas las páginas (.html, .mht, .mhtml) y se vuelve a aplicar al recargar. Mientras no se elija ninguno, la página se abre oscura si el sistema está en modo oscuro.
- El resaltado de la lectura en voz alta y el de la búsqueda se siguen viendo con cualquier tema.

### 📄 El PDF de un libro se lee bien en voz alta
- Imprimir a PDF desde el lector de libros con un tema oscuro daba un PDF con texto en imagen: sombras, fondo oscuro y la fuente variable se convertían en dibujos. Al imprimir se usan ahora texto negro sobre blanco, una fuente serif del sistema y sin sombras ni filtros.
- El lector de PDF lee el texto de los PDF que crean Chrome y Android (Skia), también en cirílico y otros alfabetos. Antes salían letras sueltas, palabras pegadas o letras equivocadas. Ahora se ordena por su posición en la página, se usan los anchos reales de cada letra, se leen los rangos ToUnicode con lista y el texto dentro de formularios (Form XObject) y de flujos de objetos.

# OpenManager v3.6.14: Leer en voz alta páginas HTML y libros TXT

### 🔊 Lectura en voz alta en más formatos
- **HTML y MHTML:** el visor de páginas web tiene ⋮ → «Leer en voz alta», con la misma barra que los libros y los PDF (anterior, pausa, siguiente, velocidad y motor de voz). Lee la página bloque a bloque desde el primero que se ve en pantalla, resalta el que está leyendo y lo mantiene a la vista. Se salta lo que la página oculta (menús, diálogos) y sus scripts.
- **TXT en el editor:** ⋮ → «Leer en voz alta» lee el texto párrafo a párrafo desde la línea del cursor, y el cursor sigue al párrafo que se lee. Las líneas seguidas forman un párrafo; las líneas en blanco los separan, y un bloque muy largo se lee en varias partes.
- El idioma de la voz se elige según el texto de la página o del libro.

# OpenManager v3.6.13: Leer en voz alta un PDF escaneado sin que se cierre la app

### 🔊 PDF escaneados y lectura en voz alta
- Pedir «Leer en voz alta» en un PDF escaneado grande (páginas que son solo imágenes) podía cerrar la app: para buscar texto se leía el archivo entero varias veces y la copia en memoria ocupaba hasta tres veces su tamaño. Ahora se lee una sola vez, sin copias, y se saltan los datos de las imágenes. La app avisa de que el PDF no tiene texto que leer porque sus páginas son imágenes.
- Los datos de una imagen que por casualidad contienen algo parecido a la cabecera de un objeto PDF ya no se confunden con una página: el texto de esas páginas se sigue leyendo bien.

# OpenManager v3.6.12: Libros FictionBook grandes y un visor PDF más robusto

### 📚 Libros FB2 de 40 MB que no abrían
- Un libro FictionBook (`.fb2`) muy grande, con muchas imágenes incrustadas, no se abría: el archivo entero se cargaba en memoria. Ahora se lee por partes y solo se guardan las imágenes que el libro muestra, empezando por la portada.
- Los FB2 con marcado roto (entidades HTML como `&nbsp;`, etiquetas cruzadas o sin cerrar, `&` sueltos, atributos repetidos) se abren en lugar de dar error. Se respeta la codificación declarada (windows-1251, KOI8-R…).
- Si un libro no cabe entero en la memoria del teléfono, se muestra su primera parte con un aviso, en lugar de un error.

### 📄 Visor PDF
- Buscar o «Copiar todas las páginas» leía y analizaba el archivo entero una vez por página. Ahora se analiza una sola vez y se recuerda el texto de cada página: la segunda búsqueda es inmediata.
- Si una página no cabe en memoria a la máxima nitidez, se muestra a menor resolución en lugar de quedar en blanco con error.
- Un PDF dañado ya no puede cerrar la app al extraer su texto.

# OpenManager v3.6.11: Cada panel con su propio orden y tirador para redimensionar los paneles

### 🔃 Cada panel con su propio orden (#18)
- Ordenar un panel (⋮ → Ordenar y vista) cambiaba también el otro: los dos compartían el mismo orden. Ahora el panel izquierdo y el derecho guardan cada uno el suyo (nombre, tamaño, fecha, tipo, invertido, carpetas primero), como en MT Manager, y lo conservan al reiniciar la app.
- Al actualizar, el panel derecho empieza con el orden que ya tenías, así que nada cambia hasta que ordenes uno de los dos.
- Un orden guardado con «Sólo para esta carpeta» sigue teniendo prioridad en los dos paneles.

### ↔️ Redimensionar los paneles (#19)
- Hay un **tirador** pequeño sobre la barra inferior, en la línea entre los paneles. Arrástralo de lado para ensanchar un panel y leer los nombres largos enteros.
- Llévalo hasta el borde para **ocultar el otro panel**: el tirador se queda en el borde de la pantalla, listo para sacarlo otra vez. Si ocultas el panel activo, el otro pasa a ser el activo.
- Un toque en el tirador vuelve a **mitades iguales**. Cerca del centro se ajusta solo a la mitad. El tamaño se guarda al reiniciar.
- Ir a un panel oculto, por ejemplo al abrir un marcador en él, lo vuelve a mostrar a mitades iguales. La vista en cuadrícula recalcula sus columnas con el nuevo ancho.
- Se puede quitar en **Preferencias → Apariencia → Tirador para redimensionar paneles**. Sin él, los paneles vuelven a mitades iguales.

# OpenManager v3.6.10: Abrir archivos con otras apps y traducción automática de archivos JSON (vietnamita incluido)

### 📂 Abrir archivos con otras apps (#17)
- Nuevo ajuste en **Preferencias → General → Abrir archivos con otras apps**. Al activarlo, tocar un archivo muestra el selector de apps de Android en lugar del visor integrado, sea cual sea su extensión. En el selector siguen apareciendo el editor y «Abrir con…» de OpenManager.
- Las carpetas, los comprimidos y los APK se siguen abriendo en la app. Una herramienta fijada como predeterminada para un tipo (pulsación larga en «Abrir con…») sigue teniendo prioridad.
- Viene desactivado: si no lo activas, nada cambia.

### 🌐 Traducción automática en el modo traducción JSON (#15)
- El modo traducción de los archivos JSON (⋮ → Modo traducción) tiene ahora **Traducir automáticamente…**, con los mismos motores que el traductor ARSC: Google, MyMemory y LibreTranslate.
- El idioma destino se deduce del nombre del archivo (`vi.json` → vietnamita, `zh_CN.json` → chino simplificado…), o se elige en la lista, donde está **Tiếng Việt (vi)**.
- Cada texto traducido queda como una edición: se puede revisar uno a uno y el archivo solo cambia al pulsar Aplicar.

# OpenManager v3.6.9: Borrar copias de boot.img sin aviso de DirtyFlag, búsqueda siempre visible en el editor y lista de videos en el orden del panel

### 🛡️ DirtyFlag / DFRoot: una copia de boot.img en tu almacenamiento es tuya
- Borrar o renombrar un `boot.img`, `vbmeta.img`, `init_boot.img`… guardado en el almacenamiento interno o en la SD (`/storage/emulated/0`, `/sdcard`) mostraba el aviso «Estás intentando algo peligroso para DirtyFlag». Una copia ahí no puede impedir que el teléfono arranque, así que ya no se pregunta (como en MT Manager). Las particiones reales (`/dev/block/…`), los archivos del sistema y flashear una imagen siguen protegidos.

### 🔍 Buscar en el editor también mientras editas
- Al editar (YAML, JSON, código…) la lupa solo estaba en la barra inferior, fuera de la pantalla hasta deslizarla. Ahora **Buscar** queda siempre en la barra superior, como en MT Manager.

### 🎬 Lista de reproducción de videos en el orden del panel
- El modo **Aleatorio** quedaba guardado para siempre: después de usarlo una vez, todas las carpetas se reproducían mezcladas aunque el panel estuviera ordenado por tamaño, fecha o invertido. Ahora Aleatorio dura mientras el reproductor está abierto, y cada video que abres desde un panel se reproduce en el orden de ese panel.

# OpenManager v3.6.8: Editor de texto: ajuste de línea en líneas enormes otra vez, archivos de texto grandes enteros e Ir a línea en archivos por partes

### 📝 Ajuste de línea en JSON/Base64 de una sola línea (regresión de 3.6.3)
- Desde la 3.6.3 el editor desactivaba el **Ajuste de línea** en cualquier línea de más de 64 KB: un JSON minificado o una cadena Base64 de 2 MB se veían como una sola fila cortada. Vuelve a respetarse tu preferencia (el ajuste se calcula en segundo plano, como en la 3.6.0); solo se omite en textos enormes que no pueden abrirse por partes (dentro de un comprimido, por SAF).

### 📄 Archivos de texto grandes enteros, con sus números de línea reales
- Desde la 3.6.3 todo archivo local de más de 2 MB se abría por partes, aunque fuera un log normal: los números de línea empezaban en 1 en cada parte. Ahora un texto normal se carga entero hasta el límite del editor (como antes y como MT Manager); solo los archivos con líneas enormes (JSON minificado) o por encima del límite se abren por partes.

### 🎯 Ir a línea en archivos abiertos por partes
- Abrir un resultado de **Buscar en archivos** o una línea de Smali en un archivo abierto por partes se quedaba en la primera parte, en su última línea. Ahora se abre la parte que contiene esa línea y el cursor va a ella.

# OpenManager v3.6.7: Tamaño de carpetas en vivo en Propiedades, reproductor sin avisos emergentes y Mover con pulsación larga en paneles iguales

### 📁 Propiedades: tamaño en tiempo real (Issue #13)
- **El tamaño de una carpeta crece mientras se calcula**, como en MT Manager: carpetas, archivos y peso total se actualizan en vivo en lugar de mostrar «Calculando…» hasta el final.
- El texto «Calculando…» de Propiedades y del cálculo de hash ya aparece traducido en todos los idiomas.

### 🎬 Reproductor de video sin avisos técnicos
- **Ya no aparecen mensajes emergentes sobre el decodificador** («supera las capacidades del decodificador», «decodificación por software») encima del video. El video se reproduce igual y ese dato sigue disponible en el panel de estadísticas.

### ✂️ Mover con la misma carpeta en ambos paneles
- **La pulsación larga en Mover vuelve a cortar al portapapeles** aunque los dos paneles muestren la misma carpeta, para pegar en otro sitio. Antes el botón quedaba deshabilitado por completo; ahora el toque normal avisa de que origen y destino coinciden.


# OpenManager v3.6.6: Firma V1+V2+V3 clara en el diálogo y autocompletado del editor como preferencia

### ✍️ Firma de APK: esquemas V3 visibles (Issue #11)
- **La opción recomendada ahora se llama `V1 + V2 + V3`:** antes decía «V1 + V2» aunque la firma ya aplicaba también el esquema V3. La etiqueta y la descripción reflejan el comportamiento real (JAR + APK Signature Scheme v2 y v3).
- **Nueva opción `V2 + V3 (Moderno - Android 7.0+)`:** firma con los esquemas v2 y v3 sin la firma JAR v1 heredada, para quien solo apunta a dispositivos modernos, igual que en MT Manager.
- Los mensajes de progreso y de éxito muestran el nombre legible del esquema en vez del identificador interno.

### ⌨️ Autocompletado del editor en Preferencias
- **Nuevo interruptor «Autocompletado de código»** en Preferencias del editor de texto (activado por defecto): sugerencias tipo MT al escribir XML (nombres de etiqueta, atributos `android:` y valores) y Smali. Quien no lo quiera puede apagarlo.


# OpenManager v3.6.5: Envío directo entre comprimidos en doble panel y compartir archivos sin descomprimir

### 📦 Operaciones directas en comprimidos (Issue #8)
- **Empuje directo entre dos comprimidos:** cuando cada panel tiene abierto un comprimido ZIP/APK/JAR/AAR distinto, puedes copiar o mover archivos y carpetas directamente de un comprimido a otro mediante los botones entre paneles, el menú contextual (`Copiar >>` / `Mover >>`) o copiar y pegar, sin extraer manualmente a una carpeta intermedia y conservando alineación y opciones de firma en APK.
- **Compartir sin descomprimir:** ahora puedes compartir archivos o carpetas seleccionadas directamente desde el interior de un archivo comprimido hacia otras aplicaciones mediante extracción temporal transparente en caché y descriptor compatible en `FileProvider`.

# OpenManager v3.6.4: Lectura en voz alta (TTS) en libros y PDF, lista de reproducción en el reproductor de video, acciones de paquete en el editor DEX, autocompletado tipo MT y colores en archivos con líneas enormes

### 🔊 Lectura en voz alta y desplazamiento automático
- **TTS en DOCX/EPUB/FB2/MHTML:** nueva opción *Leer en voz alta* con barra inferior (Reproducir/Pausa, párrafo anterior/siguiente, velocidad 0.75×–2.0× y selector del motor de voz instalado). El párrafo que se lee se resalta y la página lo sigue; el idioma de la voz se elige según la escritura del texto (cirílico, chino, japonés, coreano…).
- **TTS en PDF por páginas:** lee el texto de cada página, salta las páginas sin texto y avisa si el PDF solo contiene imágenes.
- **Desplazamiento automático:** en los libros, con 10 velocidades, pausa mientras tocas la pantalla y se detiene al llegar al final.

### 🎬 Reproductor de video
- **Lista de reproducción de la carpeta:** botones Anterior/Siguiente, paso automático al siguiente video al terminar, modo aleatorio y orden natural de nombres (`Episodio 2` antes que `Episodio 10`).
- **Rotación automática por sensor** como cuarto modo del botón de rotación.
- **Seleccionar desde el reproductor:** casilla en la barra superior; la selección vuelve a la lista de archivos, como en el visor de fotos.

### 🛠️ Editor DEX y editor de código
- **Apktool multi-DEX automático (fix 64K / 512 MB):** al recompilar un APK cuyo `classes*.dex` supera las 65.536 referencias (`Unsigned short value out of range`), se divide automáticamente en DEX adicionales manteniendo el orden numérico y las clases del manifiesto en `classes.dex`, limita hilos paralelos en dispositivos con heap ≤ 512 MB e incluye respaldo `const-string/jumbo` en el editor DEX.
- **Acciones de paquete:** mantener pulsado un paquete permite buscar dentro de él, añadir una clase vacía, exportar su Smali en ZIP y renombrarlo actualizando todas las referencias en todos los DEX.
- **Autocompletado tipo MT:** etiquetas, atributos y valores para XML/`AndroidManifest.xml`, y directivas e instrucciones Dalvik para Smali.
- **Colores en archivos con líneas enormes:** solo las líneas de más de 10.000 caracteres quedan sin colorear; el resto del archivo mantiene el resaltado.
- **Expresiones regulares largas:** búsquedas con patrones muy largos o muy anidados sin cortes ni cierres inesperados.

# OpenManager v3.6.3: Editor DEX++ multi-DEX con borrado y búsqueda profunda, lectores nativos EPUB/FB2/MHTML, blur reforzado sin parpadeo en Bóveda, JSON grandes fluidos y Apps en ejecución con KernelSU

### 🛠️ Editor DEX++ mejorado (Multi-DEX, borrado, búsqueda y guardado directo en APK)
- **Selección multi-DEX y guardado real en APK:** al abrir `classes.dex` dentro de un APK con varios DEX (`classes2.dex`, `classes3.dex`, etc.) puedes elegir abrirlos juntos en una sola vista, guardar los cambios directamente dentro del APK alineado (`ArchiveWriteBack`) y firmarlo al instante.
- **Eliminar paquetes y clases:** mantén pulsado cualquier paquete (por ejemplo `com.pairip`) o clase para eliminarlo del DEX o de todos los DEX seleccionados.
- **Sin corte de 10.000 cadenas y búsqueda profunda:** carga todas las cadenas MUTF-8 completas, busca también por nombres de métodos/campos (como `main`) en la pestaña Clases y añade **Búsqueda profunda (código y cadenas)** más acciones sobre cadenas (*Buscar usos* y *Reemplazar en el DEX*).

### 📖 Lectores nativos para EPUB, FB2 y MHTML y mejor manejo de DJVU/CHM
- **EPUB, FB2 y MHTML integrados:** apertura nativa de `.epub`, `.fb2` / `.fb2.zip` (corrigiendo la compatibilidad XML en Android) y archivos web `.mht` / `.mhtm` / `.mhtml` con conservación de título y recursos embebidos.
- **`.djvu` / `.djv` y `.chm`:** icono propio de libro electrónico y apertura externa segura sin fallos en el visor de imágenes o texto.

### 🔐 Bóveda y editor de textos grandes
- **Blur al pausar video en Bóveda sin parpadeo:** desenfoque y oscurecimiento más intensos (`VAULT_SPEC`) generados en bitmap con 3 pasadas sin bordes parpadeantes sobre `SurfaceView`.
- **JSON grandes sin congelamientos:** archivos locales > 2 MB se abren paginados automáticamente y desactivan el ajuste de línea síncrono en líneas enormes (> 64 KB).

### ⚙️ Apps en ejecución y Visor de fotos
- **KernelSU y root:** lectura segura mediante `exec()` con tiempo límite y respaldo por `dumpsys activity processes`, mostrando todos los procesos activos en dispositivos KernelSU.
- **Cerrar apps y selección múltiple:** botón visible de limpieza en la barra superior de *Apps en ejecución* y nueva casilla de selección múltiple en el *Visor de fotos* para compartir, borrar o devolver la selección a la lista.

# OpenManager v3.6.2: Modo traducción ARSC tipo MT con diccionarios, visor clásico `.doc`/`.rtf`, respaldo real de ajustes, iconos Duotone/Simple renovados y donaciones Crypto

### 🌐 Modo traducción ARSC tipo MT y diccionarios
- **Traductor ARSC completo por idiomas:** al abrir `resources.arsc` (o desde *Funciones → Modo traducción ARSC* en un APK) puedes comparar el idioma de referencia (`Ref`) frente al de destino, buscar y filtrar cadenas (*Todas*, *Sin traducir*, *Editadas* u ocultar cadenas técnicas), crear configuraciones de idioma nuevas (`zh-rCN`, `es`, `ru`, etc.) y avanzar cadena a cadena con *OK, SIGUIENTE*.
- **Protección de marcadores y autotraducción por lotes:** aviso en vivo si faltan o cambian placeholders (`%1$s`, `%d`, etiquetas HTML) y autotraducción en lotes con protección automática de marcadores (`Google GTX`, `MyMemory` o `LibreTranslate`).
- **Diccionarios compatibles con MT y JSON:** genera diccionarios `.txt`/`.mtd` (estilo MT) o `.json` y aplícalos para traducir otros idiomas o APKs en un toque (disponible también en el modo de traducción JSON).
- **Escritura directa en APK:** guarda los cambios directamente dentro del APK conservando la alineación de `resources.arsc` y ofrece firmarlo al instante.

### 📄 Visor nativo para documentos `.doc` clásicos y `.rtf`
- **Lectura real de `.doc` binarios (Word 97-2003):** nuevo motor en Kotlin para contenedores OLE2 con reconstrucción de *Piece Table*, detección de texto Unicode UTF-16LE / cirílico CP1251 y limpieza de códigos de campo internos de Word, además de soporte para `.rtf`.

### ☁️ Respaldo y restauración real de ajustes (Local y Nube)
- Se reemplazó el aviso de marcador de posición por **Exportar/Importar copia de seguridad** real usando el selector del sistema (SAF), permitiendo guardar y restaurar tus preferencias en formato JSON tanto en el teléfono como en apps en la nube (Google Drive, Nextcloud, OneDrive, etc.), excluyendo contraseñas, bóveda y secretos locales.

### 🎨 Iconos Duotone y Simple, editor, barra lateral y Terminal
- **Packs de iconos renovados:** **Duotone** rediseñado en tonos negros y grises clásicos con mayor variedad según el tipo de archivo; **Simple** limpio sin fondo 3D artificial y con nuevo icono de Terminal.
- **Cambio de tema fluido e icono de luna:** icono de luna unificado entre Ajustes y la barra lateral, aplicando el cambio Claro/Oscuro al terminar de cerrar el panel lateral para eliminar microcongelaciones y tirones.
- **Terminal y Editor de texto:** el botón de apagar en Terminal cierra directamente la sesión sin enviar `Ctrl+C`; el editor suma fuente estilo **MT (`RobotoMT`)** y devuelve la barra de **Reemplazar** visible de acceso rápido.

### ⚙️ Apps en ejecución y Donaciones
- **Apps en ejecución:** recarga inmediata al volver tras otorgar *Acceso de uso*.
- **Donaciones en Información:** el botón de **Binance** abre directamente la app nativa de Binance antes de recurrir al navegador, y se añade el botón redondo **Crypto** con **USDT (BEP20)**, **BTC** y **GRAM (TON)** con sus iconos oficiales y copia en un toque.

# OpenManager v3.6.1: buscador persistente sin slop, copias SFTP con MB/s, miniaturas rápidas en Bóveda, visor PE (.exe), barra de estado clara y desinstalar-para-bajar versión

### 📝 Editor de texto: buscador persistente y limpio en todos los temas
- **Memoria entre archivos:** al abrir el buscador en otro archivo se conserva automáticamente la última búsqueda, el texto de reemplazo y las opciones (`Cc`, `W`, `.*`).
- **Diseño plano y contraste real:** se renovó la barra inferior del buscador para integrarse sin recargos visuales con los temas **Claro/Blanco**, **Oscuro**, **AMOLED negro puro (`#000000`)**, **One Dark**, **Dracula**, **Monokai** y **GitHub Dark**, con texto legible de alto contraste WCAG sobre acento.

### 🚀 VPS (SFTP): copias más rápidas, velocidad en vivo (`MB/s`) y Home local
- **Pipelining SFTP + búfer de 256 KB:** las transferencias por SFTP envían lecturas y escrituras asíncronas en paralelo para saturar enlaces de alta latencia.
- **Velocidad en tiempo real:** la notificación de progreso de transferencia ahora muestra la velocidad suavizada (`MB/s`, `KB/s`, etc.).
- **Botón Home desde archivos VPS:** tocar el icono de **Inicio** mientras exploras archivos de una VPS cierra esa vista y libera su conexión SFTP para volver directo al almacenamiento local del teléfono.

### 🔐 Bóveda y explorador de archivos
- **Miniaturas en Bóveda sin cuadros grises:** planificación LIFO para priorizar lo visible en pantalla al desplazarse, más hilos decodificadores dedicados, re-sincronización al reutilizar vistas y recaptura automática de respaldo.
- **Visor PE/COFF para `.exe` y `.dll`:** abrir binarios Windows con *Abrir como → Visor de comprimidos* muestra sus secciones reales (`.text`, `.rdata`, `.data`, `.bss`, `COFF_SYMBOLS`, `CERTIFICATE`, etc.) en lugar de un único `data (0 B)`.
- **Barra de estado en modo claro y gestos Atrás:** la barra de estado conserva color e iconos oscuros legibles en modo claro (incluido fondo personalizado y Android 15+), y el gesto Atrás en pantalla dividida mantiene el foco del panel activo.
- **Instalador de APK:** al intentar instalar una versión anterior de una app ya instalada sin root, ofrece desinstalar la versión actual y continuar automáticamente con la instalación del APK.
- **Tamaño y conteo al eliminar:** el diálogo de confirmación de borrado calcula y muestra en segundo plano (con motor nativo Rust) el tamaño total y el número de elementos seleccionados.

# OpenManager v3.6.0: APK más ligero con núcleo Rust unificado, ID2Name en XML binarios, ajuste de línea en archivos enormes de una línea y editor SQLite completo

### 🦀 Núcleo nativo Rust unificado y seguridad de memoria
- **APK más ligero:** Se fusionaron las librerías nativas de Rust (`om-vault`, `om-box` y extractor) en una única librería compartida `libomextract.so` con lanzadores ligeros para sus utilidades CLI, eliminando copias duplicadas de la librería estándar y compresores.
- **Terminal PTY y XML binarios en Rust:** El puente del terminal (`PTY`) se reescribió en Rust con manejo seguro de descriptores RAII (reemplazando código C heredado), y el decodificador rápido de `AndroidManifest.xml` y `resources.arsc` se implementó en Rust seguro (`#![forbid(unsafe_code)]`).

### 🧩 XML binarios (AXML) con opción `ID2Name`
- Al abrir `AndroidManifest.xml` u otro XML compilado de un APK, el menú del editor incluye ahora el interruptor **`ID2Name`** para alternar entre los nombres legibles de `resources.arsc` (`@string/...`, `@android:...`) y los identificadores hexadecimales sin resolver (`@0x7F...`), protegiendo nombres ofuscados duplicados para evitar colisiones al recompilar.

### 📝 Ajuste de línea instantáneo en Base64/JSON de una línea (2+ MB)
- Los archivos enormes de una sola línea (como cadenas Base64 o JSON minificado de varios megabytes) ya se ajustan visualmente con **Ajuste de línea** sin bloquear la interfaz ni disparar asignaciones de caché gigantes en memoria.

### 🔙 Navegación Atrás en almacenamiento y Pegar al renombrar
- Pulsar **Atrás** ahora se detiene en la raíz del almacenamiento interno/SD (incluidos los alias canónicos `/sdcard` y con acceso root activado), mientras que tocar **`..`** en la lista sigue permitiendo subir a `/` cuando hay root.
- Los diálogos de **Renombrar** y creación ahora incluyen un botón **Pegar** sin cerrar el diálogo que inserta nombres limpios desde el portapapeles sobre la selección actual.

### 🗄️ Editor SQLite al nivel de MiXplorer
- Mantiene la edición rápida al tocar una celda (incluidas tablas `WITHOUT ROWID`) y añade **barra de filtro**, botón **`+` para insertar filas**, **pulsación larga para editar o borrar toda la fila**, **consola SQL**, creación de **nuevas tablas** y **exportar/importar CSV y SQL**.

# OpenManager v3.5.9: el editor abre textos rusos (Windows-1251) sin caracteres raros, sin parpadeo al volver de una carpeta vacía y archivos dentro de APK que vuelven a abrirse

### 📝 El editor detecta la codificación del archivo
- Un `.txt` ruso guardado en **Windows-1251** (lo normal en Windows) se abría como UTF-8 y cada letra salía como "�". Ahora el editor **detecta la codificación al abrir**, como MT Manager: marca BOM, UTF-16 sin marca, UTF-8, ruso en **Windows-1251, KOI8-R o CP866**, chino en **GB18030/GBK** y texto occidental en **Windows-1252** (é, ñ, ü).
- Al guardar se mantiene la misma codificación, y la barra muestra cuál es. Si se elige otra en el menú **Codificación**, esa elección se respeta.
- Los archivos en UTF-8 o ASCII y los binarios se abren igual que antes.

### ✨ Sin parpadeo al volver de una carpeta vacía
- Al salir de una carpeta vacía, el icono de "No hay archivos" se desvanecía encima de la lista de la carpeta anterior y parecía un parpadeo. Ahora desaparece al instante y solo se anima al aparecer, igual que en MT Manager. Las transiciones siguen funcionando sin tener que activar el modo rendimiento.

### 🗜️ Archivos dentro de un APK o ZIP
- En la 3.5.8, abrir un archivo dentro de algunos APK daba "No se pudo abrir el archivo: UnsupportedOperationException". Ya está corregido.

# OpenManager v3.5.8: editar dentro de APK y ZIP, pack de iconos Duotone, comprimidos borrados desde el otro panel y metadatos para F-Droid

### 🗜️ Editar dentro de un APK o ZIP como en una carpeta
- Dentro de un **ZIP, APK, JAR o AAR** ahora se puede **cortar, copiar, pegar, borrar y renombrar**, igual que en MT Manager. También se puede cortar desde una carpeta hacia el comprimido y sacar entradas del comprimido hacia una carpeta.
- El archivo se reescribe copiando tal cual las demás entradas: se mantiene la alineación del APK (`resources.arsc` sigue sin comprimir) y se reemplaza de forma atómica. Si es un APK, se ofrece **volver a firmarlo**.
- Pegar en la misma carpeta crea `nombre (1)`, y mover una carpeta dentro de sí misma se rechaza con un aviso claro.
- Las carpetas de un comprimido que no tienen entrada propia (las que deja APKEditor o el compresor) ya no aparecen con fecha de 1970: muestran la fecha más reciente de su contenido, como 7-Zip y MT Manager.

### 🎨 Pack de iconos Duotone
- Nuevo estilo **Duotone** en *Ajustes > Apariencia > Iconos de carpetas y archivos*. Cada tipo de archivo es una hoja de su color con su pictograma en blanco: APK, ZIP/7z/RAR, código, texto, imagen, audio, vídeo, PDF, ELF, scripts, SQLite y más. Las carpetas son azules a dos tonos.
- Todo es **VectorDrawable**, nítido en cualquier densidad, de diseño propio y generado por `tools/icons/gen_duotone_style.py`.
- **Icono de la app:** *Ajustes > Icono del lanzador* ahora sí cambia el icono entre *Predeterminado* y *Duotone*. Antes la opción no hacía nada. Incluye icono adaptativo y monocromo (Android 13+).

### 📂 Comprimido borrado desde el otro panel
- Si el ZIP o APK que tienes abierto se borra o se mueve desde el otro panel, se muestra **«El archivo comprimido ya no existe»** (con su nombre) y el panel vuelve a la carpeta superior que siga existiendo, en vez de dar un error confuso al abrir una entrada. El editor de texto muestra el mismo aviso.

### 🧹 Borrar y copiar no se detienen por lo que desaparece
- **Arreglado: `NoSuchFileException … opendir` al borrar** (por ejemplo, `Android/data` de otra app en la tarjeta SD). Lo que desaparece a mitad de la operación se omite. Una ruta que ya no está cuenta como borrada. Las carpetas `Android/data` y `Android/obb` de otras apps dan un aviso claro con *Reintentar* y *Omitir*.

### 🖼️ Bóveda más fluida
- Las miniaturas de la Bóveda se guardan en una caché de memoria ajustada al heap. Una miniatura en caché se pone al instante, sin parpadeo. Una fila reutilizada cancela la decodificación que ya no necesita.

### 📱 Apps
- **La página Apps conserva el orden elegido** entre visitas; antes volvía siempre a *Nombre A-Z* (#7).

### 📦 F-Droid, IzzyOnDroid y Obtainium
- Los metadatos de `fastlane` son ahora de OpenManager: título, descripciones en inglés, español y chino, un changelog por versión, capturas nuevas, gráfico destacado y banner de TV.
- El APK ya no incluye el bloque cifrado de metadatos de dependencias de Google. Se quitó un binario precompilado sin uso.
- Insignia de **Obtainium** en el README. En `docs/fdroid` están el borrador de solicitud para IzzyOnDroid, la receta para fdroiddata y la lista de bloqueos pendientes.

# OpenManager v3.5.7: copias de seguridad root completas, crear dentro de ZIP/APK, editor a prueba de archivos raros, listas más fluidas y donaciones

### 💾 Copia de seguridad y restauración con root
- **La app se detiene** (`am force-stop`) antes de respaldar y antes de restaurar: la base de datos SQLite (con su `-wal`) se copia completa y coherente.
- Se respaldan **datos privados, `user_de` (almacenamiento protegido del dispositivo), Android/data, Android/obb, Android/media y el APK con sus splits**, con permisos, fechas y enlaces simbólicos. Solo se excluyen `cache/`, `code_cache/` y el enlace `lib`.
- **Arreglado: apps sin librerías nativas tras restaurar.** El enlace `lib` antiguo apuntaba a la carpeta anterior de `/data/app`, que cambia al reinstalar, y pisaba el enlace bueno. Ahora se conserva el de la instalación nueva, igual que las carpetas de caché con su grupo.
- **UID nuevo:** tras reinstalar, los archivos se asignan al UID nuevo (`chown`, sin seguir enlaces) y se restauran las etiquetas SELinux (`restorecon -RF`).
- **Avisos:** OpenManager avisa cuando cambió el UID (las claves del Keystore de la app no se pueden recuperar) o el ANDROID_ID (SSAID).
- Probado de principio a fin en emulador con root, con una app tipo navegador que tiene SQLite en WAL, cookies de WebView, SharedPreferences, `user_de` y Android/data: se respalda, se desinstala, se reinstala con otro UID, se restaura, y la app lee y escribe todo sin errores de permisos ni de SELinux.

### 🗜️ Crear carpetas y archivos dentro de ZIP, APK, JAR y AAR
- **«Nuevo» funciona dentro de un archivo comprimido**, como en MT Manager: añade una carpeta (`nombre/`) o un archivo vacío sin reescribir las demás entradas. Las alineaciones del APK no cambian, el archivo se reemplaza de forma atómica y la lista se actualiza al instante. En un APK se ofrece volver a firmarlo.
- **Diálogo «Crear»:** el icono del campo indica si se creará una carpeta (sin extensión) o un archivo (con extensión). **Al tocarlo se elige a mano**, y esa elección manda sobre el nombre: por ejemplo, una carpeta `v1.2` o un archivo `Makefile`.

### 📝 Editor de texto a prueba de archivos raros
- Lectura con límite, también cuando el tamaño del archivo es desconocido o incorrecto (`content://`, rutas root). Un archivo demasiado grande muestra un aviso en vez de llenar la memoria.
- **Líneas de más de 10 KB** (JSON o JS minificado de varios MB): se abren sin colores, en modo básico, para no bloquear el editor.
- El UTF-8 dañado y los binarios renombrados a `.txt` se muestran con `�` en lugar de fallar. Cualquier error de lectura sale como mensaje claro y la app no se cierra.

### ⚡ Listas de archivos más fluidas
- El icono de cada archivo se calcula una sola vez y se guarda en caché. Ya no se vuelve a asignar la misma imagen al hacer scroll. La vibración al tocar se lee una vez por lista y no en cada fila.
- No se generan claves de miniatura para archivos sin miniatura. Las miniaturas siguen en pausa durante el desplazamiento rápido. Sigue funcionando en el modo RAM Ultra.

### 🧩 Edición rápida de APK
- **Arreglado: «Attributes end offset out of bounds: 66, max: 64»** al firmar un APK editado con Edición rápida. Ahora se corrigen el tamaño y los desplazamientos de atributos de los elementos del manifiesto binario. Si el firmador no puede leer el `minSdkVersion`, se firma con el valor conocido o con 21.

### ❤️ Donaciones
- Nueva sección **Donaciones** en *Acerca de*, con botones de **Binance Pay** y **PayPal**, como en yNotes. Funciona con todos los temas, incluido RAM Ultra.

# OpenManager v3.5.6: DFRoot y Dead Man más estrictos, avisos que explican el bloqueo y pestañas que no dejan procesos vivos

### 🛡️ DFRoot / Dead Man: lo que ahora se bloquea
- **Vaciar o sobrescribir archivos del sistema** se bloquea igual que borrarlos: `cp /dev/null`, `truncate`, `: > archivo`, `dd of=` y `mv -f` sobre `/system`, `/vendor`, `/product`, `/data/adb`, `/efs`, `/persist`, `/dev/block`…
- **Datos privados de las apps** (`/data/data`, `/data/user/*`): ya no se pueden borrar enteros ni vaciar sus bases de datos. Se sigue pudiendo **limpiar la caché** y **editar preferencias** (`sed -i`). `/data/app` (el código de las apps) también está protegido.
- **Rutas disfrazadas**: además de los enlaces simbólicos y `..`, ahora se detectan los **montajes bind** (por ejemplo, `/system` montado dentro de `/data/local/tmp`) y los **enlaces duros** que apuntan a un archivo protegido.
- **Dead Man, programas y scripts ocultos**: se bloquea ejecutar código escondido en memoria (`memfd`), **hacerse pasar por un hilo del kernel** (`kworker`), instalar **scripts que arrancan con el teléfono** y **enviar a internet datos privados** recién leídos.
- **`/data/local/tmp` y tu almacenamiento siguen libres**: crear, vaciar, mover y borrar funciona como siempre.

### 💬 Avisos que dicen qué y por qué
- La terminal muestra `[OpenManager] Blocked <operación> <ruta> (<motivo>)` y la sesión sigue funcionando. Ejemplos: «would delete or change the system», «hard link to a protected file», «would send private data it read to the internet».
- El aviso del teléfono y el historial de la calavera muestran el mismo motivo, **traducido a tu idioma**.

### 📜 Análisis de scripts antes de ejecutarlos
- Se detectan también `… | sh -s`, `cat <<EOF | sh`, código que llega por una tubería (`rev | sh`, `cat archivo | sh`) y los enlaces duros a archivos del sistema.

### 🖥️ Terminal
- **Cerrar una pestaña ya no deja procesos vivos**: primero se cuelga la sesión, como en una terminal de verdad (los trabajos en segundo plano, `cmd &`, terminan), y después se elimina lo que quede de ella. En root, la protección pasa el aviso a los procesos que vigila. Lo lanzado con `nohup` se mantiene, a propósito.
- **Salidas largas más fluidas** (`cat`, `logcat`, `find /`): el hilo principal ya no recibe miles de avisos vacíos.

# OpenManager v3.5.5: Android/data sin root (Android 10 directo, Shizuku en 11+) y copiar dentro de APK/ZIP

### 📂 Android/data y Android/obb sin root
- **Android 10 y anteriores: Android/data y Android/obb se abren directamente**, como en MT, NP Manager o apktool M, sin root, sin Shizuku y sin pedir permiso de carpeta. Antes OpenManager pedía el permiso del sistema aunque no hiciera falta.
- **Arreglado (Android 11–16): «Ruta no encontrada» en `Download/<paquete>`**. En las versiones nuevas de Android, el selector del sistema ya no deja elegir Android/data y devuelve otra carpeta (Download). OpenManager la guardaba como si fuera Android/data, así que al entrar en un paquete abría `Download/<paquete>`. Ahora se comprueba qué carpeta devolvió el selector: si no es Android/data (u obb), no se guarda y se explica por qué.
- Los permisos mal guardados por versiones anteriores **se borran solos**.
- **Diálogo más claro sin root**: propone **Shizuku** (gratis y sin root; si no está instalado o activo, el diagnóstico de Shizuku te guía paso a paso). El permiso de carpeta del sistema sigue disponible como «Probar permiso de carpeta» para los teléfonos donde aún funciona. Si el selector se niega, hay un botón para abrir Android/data en la app **Archivos del sistema** y copiar a Download lo que necesites.

### 🗜️ Copiar y pegar dentro de APK, ZIP, JAR y AAR
- **Ahora se puede copiar un archivo o una carpeta dentro de una carpeta de un APK/ZIP** (por ejemplo, `index.android.bundle` a `assets/`), como en MT Manager: con «Copiar al otro panel» o con copiar y pegar. Antes salía «No se puede copiar en un archivo comprimido».
- Solo cambian las entradas añadidas; el resto del archivo queda igual (mismos bytes y misma compresión). En un APK, `resources.arsc` y las librerías `.so` nuevas se guardan sin comprimir y alineadas, como exige Android.
- Un archivo con el mismo nombre se reemplaza. En un APK, al terminar se ofrece **firmarlo**, porque su firma ya no coincide.

# OpenManager v3.5.4: fondo personalizado, huella directa en la bóveda, miniaturas nítidas y menú lateral compacto

### 🖼️ Fondo personalizado
- **Nuevo en Ajustes › Apariencia › Imagen de fondo**: elige una imagen de la galería para ponerla detrás de los dos paneles. Puedes **oscurecerla** (0–90 %) y **desenfocarla** (opcional) con dos controles deslizantes.
- La imagen se prepara **una sola vez, en segundo plano**: se decodifica reducida (`inSampleSize`), se recorta y se escala a la pantalla, y se le aplican el desenfoque y el oscurecimiento. El resultado se guarda en WebP dentro de la app. Mientras usas la app no se calcula nada: es una sola imagen fija en RGB_565 (la mitad de memoria), y con Ultra RAM ocupa la mitad.
- **«Restaurar fondo por defecto»** borra la imagen y libera la memoria.

### 🔒 Bóveda
- **Mantener pulsado «+» pide la huella (o la contraseña) ahí mismo**, sobre la lista de archivos. La bóveda solo se abre si la verificación sale bien; si la cancelas, te quedas donde estabas.
- **Miniaturas nítidas en 16:9**: se toman a 960×540 en JPEG de buena calidad (antes eran pequeñas y borrosas). Los vídeos verticales muestran su parte central. Las miniaturas que no caben en el hueco del `.om4` se guardan cifradas aparte, en `.thumbs/`, ligadas a su archivo.
- **Las miniaturas antiguas se rehacen solas** en segundo plano al abrir la bóveda. En la lista se decodifican al tamaño de la celda y se guardan en una caché limitada (8 MB con Ultra RAM).

### ☰ Menú lateral
- **Se quita «Más herramientas»**: todas las herramientas vuelven a estar en el menú.
- Filas algo más bajas (44 dp en vez de 48) y cabeceras más compactas, **con los mismos iconos y el mismo tamaño de texto**, para que quepa todo con menos desplazamiento.

# OpenManager v3.5.3: editar tablas SQLite sin rowid, «Más herramientas» en el menú lateral, frecuencia de actualizaciones, miniaturas de la bóveda en el segundo 60 y WebDAV por http en la red local

### 🗄️ Editor SQLite
- **Arreglado: las tablas `WITHOUT ROWID` solo se podían ver** («Esta tabla no tiene rowid, así que solo se puede ver»). Ahora, como en MT Manager, cada fila se identifica por su clave primaria (de texto, numérica o compuesta), así que puedes tocar una celda, editarla o ponerla a NULL, y guardar. Solo cambia la fila editada.
- El título del diálogo de edición dice qué fila editas: `rowid 5` o `vod_id = 003t28-276`.
- Las vistas (que no tienen ni rowid ni clave primaria) siguen siendo de solo lectura.

### ☰ Menú lateral: «Más herramientas», como MT Manager
- **Nueva fila «Más herramientas»** al final de Herramientas. **Manteniéndola pulsada** (o con el botón «Administrar») se abre «Administrar herramientas»: las herramientas marcadas se quedan en el menú y las desmarcadas pasan a «Más herramientas», que las muestra con su icono. Así el menú cabe aunque tengas muchos marcadores.
- Las herramientas que se mueven ahí funcionan igual, incluida su pulsación larga (por ejemplo, Terminal).

### 🔄 Actualizaciones: elige cada cuánto
- **Mantén pulsado «Buscar actualizaciones»** (en Ajustes o en Acerca de) para elegir cada cuánto se buscan solas: cada vez que abres la app, cada día, **cada 2 días**, cada 3 días, cada semana o nunca. La frecuencia elegida se ve debajo del interruptor de actualización automática.

### 🔒 Bóveda: miniaturas
- **La miniatura de cada vídeo es ahora el fotograma del segundo 60** (o el inicio, si el vídeo dura un minuto o menos). Antes se tomaba en el segundo 30 y, además, se usaba el fotograma clave más cercano, que en vídeos con pocos fotogramas clave era el primero, el negro. Ahora se toma el fotograma exacto.
- **Los vídeos que ya estaban en la bóveda también se actualizan**: al abrirla, sus miniaturas se vuelven a tomar en segundo plano, una vez por vídeo, descifrando solo en memoria. La miniatura nueva se guarda cifrada en el mismo sitio del `.om4`, sin tocar el vídeo.

### 🌐 WebDAV
- **Arreglado: no se podía conectar a un servidor WebDAV por `http://` en una IP de la red local** (por ejemplo `http://192.168.1.100:8080`). Fallaba con «CLEARTEXT communication … not permitted» (issue #6). La configuración de seguridad de red solo permitía http a nombres como `localhost` o `.lan`, y Android no deja autorizar rangos de IP. Ahora se permite http a los servidores que añades tú. Los certificados de usuario siguen aceptándose solo en las compilaciones de depuración.

# OpenManager v3.5.2: colores de sintaxis en cualquier tamaño, menú lateral legible y permisos normales con AppOp

### 🎨 Editor de texto: los colores ya no desaparecen
- **Arreglado: el código se veía todo blanco (incluso C++).** Un archivo que pasaba el límite de coloreado se mostraba sin colores: los archivos de código grandes (más de 300 000 caracteres, o 160 000 en Ultra RAM) y **todas las partes de un archivo abierto por partes**. Ahora el editor colorea el texto por tramos, solo los que estás viendo, y la memoria no crece con el tamaño del archivo. Vale para todos los lenguajes (C/C++, Kotlin, Java, XML, JSON, Shell, Smali, Python, Rust…) y en todos los temas, claros y oscuros.
- Los tramos se cortan solo entre líneas donde no hay un comentario, una cadena o una etiqueta XML a medias, así que se colorean exactamente igual que el archivo entero.
- El tema «App» ya no deja las palabras clave del color del texto cuando el color de acento es casi blanco (o casi negro en tema claro).
- Ya no aparece el aviso «Sin colores de sintaxis: el archivo es demasiado grande».

### ☰ Menú lateral
- **Vuelve el tamaño legible**: se deshace la compactación de la 3.5.0. Títulos a 14,5 sp, subtítulos a 11,5 sp, iconos de 36 dp y filas de unos 48 dp. Solo se ha recortado el espacio vertical entre secciones.
- **Las secciones Local, Marcadores y Herramientas se pliegan** tocando su cabecera (flecha discreta), y se recuerda. Con muchos marcadores, pliega Marcadores y vuelven todas las herramientas a la vista. Si aun así no cabe, la lista se desplaza y Acerca de / Salir siguen fijos abajo.
- **Sin hueco vacío encima de Acerca de / Salir**: cuando la lista es corta, quedan justo debajo de ella.

### 📁 Android/data con Shizuku
- Si Shizuku está instalado pero todavía se está conectando al tocar Android/data, OpenManager espera un momento a que llegue en vez de pedir el permiso de SAF.


### 🔐 Aplicaciones › Ver componentes › Permisos
- **Ahora se puede quitar el permiso de cambiar el Wi-Fi (CHANGE_WIFI_STATE)**, como en App Manager. En la 3.5.1 aparecía como «De instalación, no se puede cambiar»: desde Android 10, el sistema solo dice qué AppOp tienen los permisos en tiempo de ejecución y los accesos especiales. OpenManager ya conoce también los AppOps de los permisos normales: **CHANGE_WIFI_STATE, WAKE_LOCK (mantener el dispositivo activo), VIBRATE, FOREGROUND_SERVICE, USE_FINGERPRINT, USE_BIOMETRIC, TURN_SCREEN_ON y USE_FULL_SCREEN_INTENT**. Cada uno tiene ahora su interruptor (con root o Shizuku).
- **Acceso de uso (PACKAGE_USAGE_STATS)** y los demás accesos especiales (instalar apps, mostrar sobre otras apps, modificar ajustes del sistema, todos los archivos, alarmas exactas) se cambian y se leen por su AppOp, igual que en Ajustes de Android.

# OpenManager v3.5.1: conceder y quitar permisos de otras apps, y vuelve el interruptor de colores del editor

### 🔐 Aplicaciones › Ver componentes › Permisos
- **Ahora puedes conceder y quitar los permisos de una app instalada, como en App Manager.** Cada permiso que se puede cambiar tiene su interruptor. Hace falta root o Shizuku; sin ellos, el interruptor te lo dice y se queda como estaba.
- Los permisos en tiempo de ejecución (cámara, ubicación, almacenamiento…) se cambian con `pm grant` / `pm revoke`. Los permisos normales con AppOp, como **controlar el Wi-Fi (CHANGE_WIFI_STATE)**, mostrar sobre otras apps, modificar ajustes del sistema o instalar apps, se cambian con `appops set … allow|ignore`, igual que App Manager.
- Cada permiso dice de qué tipo es: «Permiso en tiempo de ejecución», «AppOp CHANGE_WIFI_STATE» o «De instalación, no se puede cambiar» (como INTERNET, que Android no permite quitar sin desinstalar).
- El estado que ves es el real de la app instalada: antes se leía del APK y podía mostrar como concedido un permiso que no lo estaba. Con root o Shizuku también se lee el modo real de cada AppOp.

### 🎨 Editor de texto: colores de sintaxis
- **Vuelve la opción de colorido o monocromo**: ⋮ › **Resaltado de sintaxis** activa o quita los colores, aparte del tema de color.
- **En Ultra RAM, los manifiestos grandes vuelven a tener colores**: el límite sube a 200 000 caracteres (160 000 al editar).
- Si un archivo es demasiado grande para colorearlo, el editor ahora te lo dice («Sin colores de sintaxis: el archivo es demasiado grande…») en vez de mostrarlo en monocromo sin explicación.

# OpenManager v3.5.0: APKs protegidos en la edición rápida y el editor ARSC, y menú lateral completo con marcadores

### 🛡️ APKs con protección de NP Manager
- **La edición rápida ya abre los APKs con el manifiesto protegido.** Antes se detenía con «Error al analizar el manifiesto del APK: Offset 7077893 is out of range 11556». Esa protección declara en el AndroidManifest.xml (o en resources.arsc) más textos de los que caben en su tabla, y la tabla acaba invadiendo los propios textos. Android lo instala igual porque solo lee los textos que usa. Ahora OpenManager lee el archivo igual que Android: recorta la tabla a lo que de verdad cabe y corrige cualquier posición que se salga de los datos.
- Pasa lo mismo en el **editor ARSC**, en **ver AndroidManifest.xml**, en la descompilación y compilación de XML, en **eliminar la información de depuración del DEX** y en **inyectar un aviso o diálogo**.
- Los APKs normales no cambian: si el archivo está bien, se usa tal cual.

### ☰ Menú lateral
- **Con marcadores, el menú lateral sigue mostrando todas las opciones sin desplazarte.** Antes, al añadir marcadores, había que bajar para llegar a Herramientas. Ahora, si no cabe todo, el menú se compacta (filas de 40 dp y cabeceras más bajas). Si siguen siendo demasiados marcadores, su lista se desplaza por sí sola en el espacio que queda, y el resto de opciones se ve siempre.

# OpenManager v3.4.9: archivos de texto enormes por partes, menú ⋮ completo y botones de selección en Ajustes

### 📝 Editor de texto: archivos de más de 20 MB
- **Los archivos de texto grandes se abren al instante, por partes, como en MT Manager.** Antes, un .txt o un log de más de 20 MB solo se podía abrir en HEX o en solo lectura. Ahora se abre por partes de 1 MB, que puedes cambiar a 512 KB o 2 MB. Solo la parte que ves está en memoria, así que un archivo de 25 MB o de varios GB no satura la memoria ni bloquea la app.
- Cada parte termina en un salto de línea, así que no se corta ninguna línea ni ningún carácter (acentos, ñ, emojis, chino…). Una línea gigantesca sin saltos se corta en el límite de un carácter.
- **Barra de partes**: anterior, «Parte N / M» con su rango de bytes y siguiente. Al tocar la etiqueta se abre **Ir a la parte** y el **tamaño de parte**. Si cambias de parte con cambios sin guardar, te pregunta si quieres guardarlos.
- **Guardar edita solo esa parte**: sus bytes nuevos sustituyen a los antiguos dentro del archivo, sin cargarlo entero. El archivo se escribe a un temporal y luego se renombra, así que un fallo lo deja como estaba. La copia .bak sigue funcionando si la tienes activada.
- Los archivos binarios grandes siguen ofreciendo el editor HEX.

### ⋮ Menú del editor
- **Vuelven al menú ⋮ Ajuste de línea, Números de línea, Mostrar espacios y tabulaciones, y Tema de color**, que se habían quitado por error.
- Posición anterior y siguiente pasan a ser teclas de la barra inferior, junto a las flechas del cursor.
- Deshacer, Rehacer y Buscar ya no se repiten en el menú cuando están en la barra inferior. Si la barra está oculta, siguen en el menú.

### ⚙️ Ajustes
- **Nueva sección «Editor de texto»** con **Botones al seleccionar texto**, la misma configuración que el menú flotante del editor, y el **tamaño de parte** para archivos grandes. También tiene su acceso rápido arriba, «Editor».

# OpenManager v3.4.8: OpenManager en todos los idiomas y copia .bak al guardar

### 🏷️ El nombre de la app
- **OpenManager se llama OpenManager en todos los idiomas.** Las traducciones heredadas de Material Files seguían poniendo su nombre (Material Files, 质感文件, Material Filer…) bajo el icono del lanzador y en Acerca de. Les pasaba a quien tiene el teléfono en ruso, chino, portugués, vietnamita, indonesio y más de 25 idiomas, que veían dos nombres distintos para la misma app.

### 📂 Android/data con Shizuku
- **Con Shizuku ya se entra en Android/data sin el aviso de «dar permiso a la carpeta»**, igual que con root y que en MT Manager. Al tocar la carpeta solo se contaba con el root, así que con Shizuku (incluido el modo adb) salía siempre el selector de carpetas del sistema aunque Shizuku pudiera leerla. ([#5](https://github.com/uamo11/OpenManager/issues/5))

### 🔐 Bóveda
- **«Borrar los originales tras importar» viene activado**: importar a la bóveda pasa a ser como mover el vídeo. Si quieres conservar el original, desmárcalo en el diálogo de importar o en los ajustes de la bóveda.
- **Miniaturas sin pantalla negra**: la miniatura se toma a los 30 segundos del vídeo (a los 15 en los vídeos cortos). Si ese fotograma sigue casi negro, se prueba un momento posterior. Vale para los vídeos que importes a partir de ahora.
- **Tercer tamaño, «Miniaturas grandes»**: el botón de vista pasa por lista, miniaturas y miniaturas grandes. Las grandes ocupan todo el ancho y solo muestran la imagen con su calidad (8K, 4K, 2K, FHD, HD o SD).

### 🛡️ Ejecución protegida
- **Una biblioteca `.so` ya no se ofrece como programa**: al tocarla se explica que es una biblioteca que cargan las apps y que no se puede ejecutar sola. Antes se lanzaba, el sistema la rechazaba («Could not find a PHDR», código 134) y aun así la tarjeta decía «Todo en orden».
- **Un programa que se cierra por un fallo ya no sale como «Todo en orden»**: el título pasa a «Seguro, pero falló» y se indica la señal y el código («Se cerró con un error (señal 6, código de salida 134)»). En los detalles técnicos, «needed» ya no incluye la propia biblioteca.

### 📝 Editor de texto
- **Copia de seguridad al guardar**, como en MT Manager (Preferencias del editor, desactivada por defecto): antes de sobrescribir un archivo se guarda su versión anterior junto a él como `nombre.bak`.

# OpenManager v3.4.7: bases de datos editables, «+» de un solo campo y bóveda en segundo plano

### 🗄️ Visor SQLite
- **Las bases de datos se editan**: toca una celda para cambiar su valor o dejarla en NULL, y guarda con el botón de la barra. Si sales con cambios sin guardar, se te pregunta antes.
- **Soporte de -wal y -shm**: la base de datos se abre siempre desde una copia en la caché junto con sus archivos `-wal`, `-shm` y `-journal`. Así se ven también las últimas filas que la app todavía no había pasado al `.db` (por ejemplo, las bases de `/data/data/<app>/databases/` abiertas con root).
- **Al guardar se respeta la app dueña**: primero se fusiona el `-wal` en el `.db` y se borran los `-wal`/`-shm` antiguos. Después se devuelven el mismo dueño y grupo (UID:GID), los permisos originales (660 si no se conocen), el contexto SELinux y el modo de diario (WAL o clásico), para que la app no falle al abrirla.
- Las bases que vienen de un archivo comprimido o de otra app se abren en solo lectura. Las tablas sin `rowid` y los datos binarios (BLOB) se pueden ver, pero no editar.
- **Icono propio de base de datos** (`.db`, `.sqlite`, `.sqlite3`, `.db3`) en los seis estilos de iconos.

### ➕ Crear
- **El botón + pide solo el nombre**, sin elegir antes el tipo: `carpeta` crea una carpeta, `nota.txt` crea un archivo, `x.zip` crea un zip vacío y `clave.jks` o `clave.bks` abre directamente el generador de keystores con ese nombre y formato.

### 🔐 Bóveda
- **Importar en segundo plano**: la importación sigue con una notificación aunque salgas de la bóveda, y los vídeos que añadas mientras tanto se suman a la misma cola.
- **Varios vídeos a la vez** desde el explorador (mantén pulsado un archivo para elegir varios).
- **Vista en miniaturas**: un botón en la barra cambia entre lista y cuadrícula (dos columnas en el teléfono, más en pantallas anchas).

### 📝 Editor de texto
- **El cursor ya no «vuela» al arrastrarlo**: el cursor y su tirador se quedan sobre el texto, en el sitio exacto donde caerá («h|ola»), en vez de flotar bajo el dedo entre dos líneas.
- **Fuente y colores como en MT Manager** (Preferencias): OpenManager Mono, monoespaciada del sistema, sans, serif o tu propio archivo `.ttf`/`.otf`, además del interlineado. Puedes cambiar cada color (fondo, texto, números de línea, línea actual, cursor, palabras clave, tipos, cadenas, números y comentarios) y restablecerlos todos.
- **Menú ⋮ más ligero**: ajuste de línea, números de línea, caracteres invisibles, solo lectura y tema pasan a Preferencias, junto con la configuración del menú de selección.

### ℹ️ Acerca de
- La tarjeta «Agradecimientos y Proyecto Base», con tres filas, pasa a ser **una sola línea discreta** al final: «Basado en Material Files de Hai Zhang (GPL-3.0)», que abre su repositorio. El aviso completo de su licencia sigue en Licencias. En Ajustes, «Agradecimientos» abre ahora la lista de todos los proyectos de código abierto que usa OpenManager.

### 🧩 Editor ARSC
- **Recursos útiles**, como en MT Manager: cada recurso muestra su tipo, su ID (`0x7f…`) y su valor en cada configuración (idioma, densidad, noche…). Las cadenas se editan desde ahí y la búsqueda también encuentra los ID y los valores.
- **Guardar ya no pierde los estilos de texto** (negritas, cursivas y demás etiquetas de las cadenas con estilo).

# OpenManager v3.4.6: la bóveda elige los vídeos en el explorador de OpenManager

### 🔒 Bóveda
- **El botón + abre el explorador de OpenManager** para elegir los vídeos, como en MT Manager, en lugar del selector de archivos de Android. Ves todo el almacenamiento con las mismas carpetas y vistas de siempre, puedes marcar varios vídeos a la vez, y la opción «Borrar los originales» borra directamente los archivos elegidos.

# OpenManager v3.4.5: menú de selección configurable y panel del editor sin gestos

### 📝 Editor de texto
- **Preferencias → «Menú de selección»**: elige qué botones aparecen al seleccionar texto. Están todos: Seleccionar todo, Cortar, Copiar, Pegar, Selección larga, Eliminar, Compartir, Traducir, Comentar y Abrir enlace. Por ejemplo, puedes quitar el botón de traducir. Es la misma lista que «Personalizar menú» del menú flotante, que sigue disponible.
- **El panel de archivos abiertos ya no se abre deslizando desde el borde izquierdo.** Ese gesto robaba el toque al seleccionar una palabra al principio de una línea y, con la navegación por gestos, chocaba con el gesto de atrás del sistema. Ahora se abre tocando el nombre del archivo en la barra inferior o desde ⋮ → «Archivos abiertos». Una vez abierto, se puede cerrar deslizando.

# OpenManager v3.4.4: el editor sigue el tema de la app y abre varios archivos

### 📝 Editor de texto
- **Lista de archivos abiertos**, como en MT Manager: al tocar el nombre del archivo en la barra inferior se abre un panel lateral con todos los archivos abiertos. Toca uno para cambiar a él, ciérralo con su ✕ o usa «Cerrar todos». Los archivos con cambios sin guardar llevan un «*» y piden confirmación antes de cerrarse.
- **Minimizar**: el botón del panel deja el editor abierto detrás del explorador. Cualquier otro archivo de texto que abras mientras tanto se añade a la misma ventana en lugar de abrir otro editor.
- Con varios archivos abiertos, **atrás cierra solo el que tienes en pantalla** y muestra el anterior.
- **El editor sigue el tema de la app** (tema nuevo por defecto, «Tema de la app»): mismo fondo, barras del color de la barra superior, texto del tema y tu color de acento para las palabras clave, el número de línea actual y la línea del cursor. Funciona en claro, oscuro y negro, y con acentos personalizados; los colores se ajustan solos si no se leerían bien sobre el fondo. Los temas fijos (One Dark, Dracula, Monokai, GitHub Dark y Claro) siguen en el selector.

# OpenManager v3.4.3: editor DEX completo, bóveda más rápida y SSH que espera a la red

### 🧬 Editor DEX
- **Las clases se abren en el editor de código**, como en MT Manager: al tocar una clase, su smali se abre en el editor completo, con colores, números de línea, búsqueda, ir a línea, deshacer y rehacer, barra de símbolos y menú de selección. Al **guardar se compila** y la clase se reemplaza en el DEX.
- Si el smali tiene un error, se muestra el mensaje del propio smali con línea y columna (por ejemplo «7:4 mismatched input…») y un botón «Ir a la línea N». Antes solo decía «Smali syntax compilation error».
- **Colores smali más ricos**: directivas y modificadores, instrucciones, registros (`v0`, `p1`), tipos (`Lpaquete/Clase;`, `[I` y las letras de las firmas), etiquetas (`:cond_0`) y `->`, cadenas, números y comentarios tienen cada uno su color.
- **Referencia smali** en el menú del editor (solo en archivos smali): todas las instrucciones con sus operandos y qué hacen, con buscador. Al tocar una, se escribe en el cursor.
- La pantalla de la clase (pestañas Métodos, Campos, Detalles y Java) sigue disponible con una pulsación larga. Su pestaña Smali ahora tiene colores y un botón «Editor de código». Tocar un método o un campo lo abre en el editor, en su línea.
- La flecha atrás de los editores DEX, ARSC y DOCX se veía blanca sobre blanco en el tema claro. Ahora se tiñe después de activar el botón «arriba».

### 🔐 Bóveda
- **Importar videos ya no tarda una eternidad**: la recompresión a HEVC (minutos por video) queda **desactivada por defecto** y se puede activar en los ajustes de la bóveda. El video se cifra tal cual, en segundos.
- Mientras un video se recomprime (HEVC o HD++ fluido) se muestran el **tiempo restante** y un botón **«Saltar»**, que detiene la recompresión de ese video y lo guarda como está.
- La carpeta de la bóveda pasa de `/sdcard/.omdata` a **`/sdcard/Android/.omdata`**. Una bóveda existente se mueve sola, sin volver a cifrar nada.

### 🖼️ Miniaturas de video
- Con las miniaturas activadas, los videos que llevan más de un día en su carpeta, en carpetas con no demasiados videos (hasta 300), guardan su miniatura en la caché del disco. Al volver a la carpeta, aunque la app se haya cerrado, aparecen al instante en vez de decodificar el video otra vez. Los videos nuevos y las carpetas enormes de la cámara solo se guardan en memoria, como antes.

### 🌐 SSH
- **Al perder el Wi-Fi ya no aparece «Conexión perdida» al instante**: Android cierra el socket en cuanto se va la red, y ese corte se trataba como un cierre normal. Ahora se reconoce como pérdida de red: la pestaña espera a que vuelva la conexión y se reconecta sola en la misma pestaña.

### 🧪 Pruebas
- E2E: tocar una clase abre su smali en el editor de código con colores smali, la referencia smali se abre desde el menú, un error de escritura da un error de compilación con su línea y, ya corregido, se compila en el DEX y el editor DEX lo vuelve a leer.
- E2E: Wi-Fi apagado con una sesión SSH abierta (sin diálogo de conexión perdida; reconexión al volver), «Saltar» durante la recompresión de la bóveda y la carpeta nueva de la bóveda con su migración.
- Pruebas unitarias del resaltado smali y de la regla de miniaturas en disco.

# OpenManager v3.4.2: ejecución protegida de binarios con semáforo

### 🛡️ Ejecutar binarios con protección
- **Lanzador de un toque**: al tocar un binario de Android (ELF) se abre un diálogo sencillo con un botón grande, «Ejecutar protegido», y un interruptor, «Bloquear internet a este archivo». «Más opciones» abre la pantalla completa de antes, con la auditoría y los demás modos de ejecución.
- El binario se copia a una carpeta privada (`/data/local/tmp/om_run_<id>` con root, la caché de la app sin root) con permisos 700, nunca 777. Se ejecuta allí vigilado por om-sentinel, y la carpeta se borra al terminar.
- La elección de bloquear internet se recuerda para cada archivo.

### 🚦 Resultado en semáforo
- Al terminar aparece una tarjeta con el resultado, en palabras claras:
  - 🟢 **Todo bien**: no intentó tocar tus apps privadas, el sistema ni persistir en tu teléfono.
  - 🟡 **Atención**: por ejemplo, «Se conectó a internet (IP:puerto)» o «Modificó N archivos en tu almacenamiento».
  - 🔴 **Amenaza bloqueada**: por ejemplo, «Intentó leer datos privados de com.banco.app — BLOQUEADO», «Intentó ejecutar código oculto en memoria — BLOQUEADO» o «Intentó instalarse para arrancar solo al reiniciar — BLOQUEADO».
- «Ver detalles técnicos (avanzado)» está plegado. Al abrirlo muestra cada llamada al sistema vigilada, la ruta real y si se bloqueó, más la cabecera ELF, las librerías y los símbolos de riesgo.
- El botón del escudo de la terminal abre la misma tarjeta, también mientras el programa sigue en ejecución.

### 🧠 om-sentinel: reglas nuevas
- **Código sin archivo**: `memfd_create` seguido de `execve`/`execveat` desde la memoria (`/proc/self/fd/…`), y procesos que se renombran como hilos del kernel (`[kworker…`, `[kthread…`). Se bloquean.
- **Robo de datos**: lecturas en `/data/data/<paquete>` de otras apps, `/data/user/N/…`, `/data/adb`, cuentas, llaves y contraseñas Wi-Fi del sistema. Se bloquean. Si además intenta conectarse a internet, se marca como exfiltración y también se bloquea. Leer `/proc/<pid>/maps` del propio programa no cuenta.
- **Persistencia**: escribir en `/data/adb/service.d`, `post-fs-data.d`, `modules`, scripts de arranque, `/system`, `/vendor`, `/dev/block/*` o `/sys/fs/selinux/enforce`. Se bloquea.
- **Sin ruido**: las lecturas de `/system/lib64`, de los shaders y drivers gráficos y de su propia carpeta no se avisan.
- **Rendimiento**: el filtro seccomp solo detiene las llamadas que importan (`openat`, `unlinkat`, `renameat2`, `memfd_create`, `execve`, `connect`/`socket` de internet, `prctl(PR_SET_NAME)`, `mount`, `ptrace`, `reboot`…). `ioctl`, `futex`, `clock_gettime`, `epoll_wait` y las lecturas y escrituras de cada fotograma van a velocidad nativa, así que los overlays (ImGui) mantienen sus FPS.

### 🖥️ Terminal
- **Fuera la barra de pestañas**: las sesiones siguen abiertas en segundo plano, pero ya no ocupan una fila. Mantén pulsada la insignia de arriba («SSH ▾», «SH ▾») para ver las sesiones abiertas. Allí puedes tocar una para cambiar a ella, mantenerla pulsada para renombrarla o cerrarla, o abrir una nueva con «+».

### 🧪 Pruebas
- Pruebas en Android real (CI, como root): un script inofensivo queda en verde y conserva su código de salida. Ejecutar desde `memfd`, renombrarse `[kworker]`, leer datos de otra app (también la real `/data/data/com.android.settings`) seguido de conexión, escribir en `service.d` y conectarse con internet bloqueado se detectan y bloquean.
- E2E de interfaz: el lanzador se abre al tocar un ELF, un programa inofensivo acaba en verde, uno que se disfraza de `[kworker]` acaba en rojo con la llamada en los detalles técnicos, «Bloquear internet» acaba en amarillo, y la carpeta privada se borra al terminar.
- Pruebas locales de om-sentinel con programas C que reproducen cada patrón (`tools/app-guard-tests.sh`), incluida una medición de que las llamadas por fotograma no se frenan.

# OpenManager v3.4.1: SSH más completo, herramientas propias en la terminal y QR del servidor FTP

### 🔐 SSH / SFTP
- **Una tarjeta, dos accesos**: en Conexiones, el menú de una tarjeta SSH tiene «Abrir terminal SSH» y «Abrir archivos por SFTP». Los dos usan las mismas credenciales guardadas, y si ya hay una sesión abierta, SFTP reutiliza esa conexión en lugar de abrir otra.
- **Indicador en vivo**: las tarjetas con una sesión abierta muestran «● Conectado» en verde. Se actualiza solo mientras la pantalla está visible.
- **Reconexión al cambiar de red**: si pasas de Wi-Fi a datos (o se cae la red) y la conexión se pierde, la pestaña espera a que vuelva la red y se reconecta sola en la misma pestaña, con los mismos túneles. Si cierras la sesión desde el servidor (`exit`, `pkill`), no se reconecta.
- **Llaves RSA**: «Generar llave» deja elegir Ed25519 (recomendada) o RSA de 3072 bits, para servidores antiguos que no aceptan Ed25519.
- **Túneles -L y -R**: en el perfil SSH hay una sección nueva «Túneles», con una línea por túnel: `L 8080:localhost:80` abre el puerto 8080 del móvil hacia el puerto 80 visto desde el servidor, y `R 9000:localhost:3000` abre el puerto 9000 del servidor hacia el 3000 del móvil. Admite hasta 8 túneles, y se valida cada línea al guardar. Al conectar, la terminal indica qué túneles se abrieron y cuáles fallaron, y los detalles de la conexión los listan.

### 🧰 Terminal: om-box
- **Herramientas propias sin instalar nada**: la app incluye `om-box`, un único binario nativo (Rust) con `ls`, `cat`, `head`, `tail`, `find`, `grep`/`egrep`/`fgrep`, `stat`, `sha256sum`, `xxd`, `tar`, `zstd`/`unzstd`/`zstdcat` y `base64`. Funciona en todas las pestañas (local y root), sin root y sin la APK de extensión.
- Las herramientas del sistema (toybox) tienen prioridad: om-box completa lo que falta, como `zstd`, o `xxd` en Android antiguos. `om-box <herramienta>` usa siempre la versión de om-box, por ejemplo `om-box tar --zstd -cf copia.tar.zst carpeta`.
- `tar` crea, lista y extrae `.tar`, `.tar.gz`/`.tgz` y `.tar.zst`, y reconoce el formato por su contenido. Al extraer rechaza rutas con `..` y enlaces que salgan de la carpeta de destino.

### 📡 Servidor FTP
- **Código QR**: «Mostrar código QR» en el servidor FTP muestra la dirección con el usuario y la contraseña dentro (`ftp://usuario:contraseña@ip:puerto/`). Al escanearlo desde otro móvil, un gestor de archivos se conecta sin escribir nada. Debajo se ven la dirección, el usuario y la contraseña, y el botón para copiar la dirección.
- **Credenciales temporales**: con esta opción, cada vez que arranca el servidor se crean un usuario y una contraseña aleatorios. No se guardan nunca y dejan de valer al detener el servidor, así que un QR que alguien haya visto no sirve la próxima vez.
- «Copiar contraseña» copia la contraseña que el servidor acepta en ese momento, también la temporal.

### 🧪 Pruebas
- E2E nuevos: túneles -L y -R de verdad contra el servidor SSH de pruebas (los dos devuelven el banner SSH), reconexión automática tras un fallo de red inyectado (vuelve a la misma pestaña con sus túneles), indicador «● Conectado» y «Abrir archivos por SFTP» reutilizando la sesión, y om-box en una pestaña local (zstd de ida y vuelta, `tar --zstd` y PATH).
- E2E nuevo del servidor FTP: con credenciales temporales, el QR muestra el usuario y la contraseña; ese usuario inicia sesión con su contraseña (230) y con una contraseña incorrecta se rechaza (530).
- Prueba de estabilidad: una pestaña SSH con túneles, una pestaña local nueva y el panel SFTP abiertos a la vez. Un comando funciona en cada pestaña, y el archivo creado por SSH aparece en el panel SFTP al refrescarlo.
- Pruebas unitarias del analizador de túneles, de las llaves RSA (sshj las lee) y de cada herramienta de om-box (`cargo test`).

# OpenManager v3.4.0: pestañas en la terminal

### 🖥️ Terminal
- **Pestañas**: debajo de la barra superior hay ahora una fila de pestañas, una por sesión abierta (shells, scripts, SSH y Telnet), que siguen ejecutándose en segundo plano. Toca una pestaña para cambiar a ella. Cada pestaña lleva su insignia: `$` local, `#` root, `▶` comando o script, `SSH` o `TEL` remota. Las que ya terminaron se ven atenuadas y conservan su salida.
- **+ abre una pestaña nueva**: local o root en la carpeta de la pestaña actual, o una conexión SSH/Telnet.
- **Mantén pulsada una pestaña** para renombrarla (por ejemplo «vps-logs») o cerrarla. La ✕ de la pestaña activa la cierra. Si dentro hay una conexión o un script en marcha, se pide confirmación antes de cortarlo.
- **«Abrir en terminal» desde los paneles** abre siempre una pestaña nueva en esa carpeta, junto a las que ya estaban abiertas, en lugar de volver a la última sesión.

### 🧪 Pruebas
- E2E nuevo de pestañas: abrir la terminal desde dos carpetas da dos pestañas en esas carpetas, y se prueba cambiar de pestaña, abrir una tercera con +, renombrar con pulsación larga y cerrar con la ✕, sin cierres.

# OpenManager v3.3.2: imagen en imagen y un APK más ligero

### 🎬 Reproductor de vídeo
- **Imagen en imagen (PiP)**: el botón nuevo de la barra superior pone el vídeo en una ventana pequeña encima de todo, que sigue reproduciéndose. La ventana tiene Retroceder 10 s, Reproducir/Pausar y Avanzar 10 s. Una pulsación larga en el botón activa (o desactiva) «Imagen en imagen al salir»: con ella, pulsar Inicio o cambiar de app mientras se reproduce pasa el vídeo a la ventana sola (en Android 12 o superior con una transición fluida). Viene desactivada para que ningún vídeo flote sin pedirlo. Al cerrar la ventana, el reproductor termina. Los vídeos de la Bóveda nunca salen en una ventana.

### 📦 Tamaño
- **R8 reduce las librerías**: el código que la app nunca usa de las librerías (Guava, Media3, Material, Kotlin, AndroidX…) ya no se incluye. El código propio de OpenManager y las librerías de ingeniería inversa (APKEditor, JADX, smali, apksig) se mantienen completos, y los nombres no se ofuscan: los registros de error de los usuarios siguen siendo legibles.

### 🧪 Pruebas
- E2E nuevos: con «Imagen en imagen al salir» activada, Inicio durante la reproducción deja el vídeo en una ventana PiP que sigue reproduciéndose; al cerrarla, el reproductor termina.
- El emulador del E2E tiene un disco de 12 GB: la parte 2 llenaba los 6 GB por defecto y adb se colgaba hasta agotar el tiempo. Todas las capturas tienen límite de tiempo.
- La comprobación de la barra lateral reintenta abrirla tras un arranque en frío.
- El E2E prueba el APK reducido con R8, el mismo código que se publica.

# OpenManager v3.3.1: la Bóveda funciona en móviles ARM con Android 11+

### 🔐 Bóveda
- **«Error de la Bóveda (2131796688)» y similares al crear la Bóveda o poner huella o PIN**: en móviles ARM de 64 bits con Android 11 o superior, el sistema marca la memoria con una etiqueta en el byte alto de cada dirección. Eso hace que la dirección de la sesión cifrada se vea como un número negativo, y la app la tomaba por un código de error. Ahora solo los códigos pequeños cuentan como error. En el emulador x86_64 de las pruebas no ocurría.
- Por el mismo motivo, al bloquear la Bóveda la sesión no se liberaba y la clave maestra seguía en memoria hasta cerrar la app. Ahora se borra al bloquear, como debe.

### 🧪 Pruebas
- Test de Rust: una dirección etiquetada (`0xB4…`) cuenta como sesión válida y los códigos de error, no.
- El E2E del ABX anota de qué app es cada diálogo «no responde», para distinguir un ANR de OpenManager de uno del emulador.

# OpenManager v3.3.0: Reproductor más fluido y privado (también en la Bóveda)

### 🎬 Reproductor de vídeo
- **Seek con el dedo mejorado**: al arrastrar en horizontal el vídeo se pausa mientras mueves el dedo y vuelve a reproducirse al soltar, solo si estaba reproduciéndose. La barra de tiempo sigue al dedo y muestra el tiempo de destino, con el modo *scrubbing* de Media3, que agrupa los saltos rápidos y decodifica solo vídeo.
- **Punto blanco en la barra**: marca dónde estabas antes del último salto, ya sea con gesto o con la barra. Tócalo para volver; el punto pasa entonces a donde estabas.
- **Gestos que ya no chocan**: un arrastre vertical (brillo o volumen) que empieza sobre la barra de tiempo se ignora. Cualquier arrastre que empiece en los bordes de gestos del sistema, como deslizar arriba para ir al inicio o bajar las notificaciones, también.
- **Teclas multimedia**: Play/Pausa, Reproducir, Pausa, Avance y Retroceso de un teclado, mando de TV o botón de auriculares controlan el reproductor (también la barra espaciadora).
- **Desenfoque de privacidad al pausar**: al pausar, el fotograma se desenfoca con un fundido. En Android 12 o superior usa `RenderEffect`; antes, una versión reducida y oscurecida. Al reanudar, el desenfoque desaparece suavemente. También al volver a la app con el vídeo en pausa.

### 🔐 Bóveda
- **Los vídeos `.om4` usan el reproductor completo**: gestos, punto de seek, desenfoque, rotación y estadísticas. Se mantienen la protección contra capturas (FLAG_SECURE) y el no recordar nada (sin posición guardada ni recientes).
- **Salir y volver durante la reproducción**: el reproductor suelta el archivo cifrado antes de que la Bóveda se bloquee. Al volver, si la Bóveda sigue abierta (por ejemplo, mientras importa), retoma donde estaba, en pausa. Si se bloqueó, el reproductor ya se cerró en segundo plano: la Bóveda pide la contraseña, sin errores de lectura ni un reproductor a medio cerrar.
- **Perfil «HD++ fluido»** (activado por defecto en Ajustes de la Bóveda › Importar): los vídeos que el decodificador por hardware de tu móvil no reproduce con fluidez se recodifican al importar, a 1440p o 1080p, con bitrate alto, la misma proporción y hasta 60 fps. Es el caso de un 4K de bitrate muy alto que iba a ~7 FPS, o de 120 fps. Se comprueba con los límites reales del decodificador (*performance points*). Los vídeos hasta 1080p60 no se tocan.

### 🧪 Pruebas
- E2E nuevos:
  - el seek con gesto pausa y reanuda;
  - aparece el punto en la barra;
  - un arrastre vertical desde la barra no cambia el brillo;
  - el desenfoque al pausar y su retirada al reanudar;
  - el reproductor de la Bóveda pausado y desenfocado;
  - salir durante la reproducción y volver, con la Bóveda bloqueada, sin errores;
  - un vídeo 2880×1620 «demasiado pesado» importado a 1920×1080.
- E2E más robusto: los volcados de UI, las capturas y las órdenes de demo tienen tiempo límite. Un emulador bloqueado ya no deja colgada toda una parte de las pruebas hasta que se cancela.
- Tests unitarios del plan HD++ (4K → 1440p/1080p, vertical, ultrapanorámico, 120 fps → 60) y de las zonas de gestos.

# OpenManager v3.2.2: Bóveda con huella más clara y bóvedas anteriores recuperables

### 🔐 Bóveda
- **«Error de la Bóveda (4)» al configurarla**: los archivos de la Bóveda están en el almacenamiento compartido (`/sdcard/.omdata`) y sobreviven a reinstalar la app o a borrar sus datos; al configurarla de nuevo chocaba con la anterior. Ahora aparece **«Bóveda anterior encontrada»** con dos opciones: **abrirla** con su contraseña (vuelven sus vídeos) o **borrarla y crear una nueva**.
- **Huella**: las opciones «Solo huella» y «Huella o contraseña de respaldo» ya no desaparecen sin explicación. Si no se pueden usar, al elegirlas se explica por qué: no hay ninguna huella registrada en el sistema, el sensor no es de clase fuerte (Clase 3) o el código que da Android.
- Al registrar la huella, la clave se toma antes de mostrar el aviso del sistema (si ese aviso detenía la pantalla, la Bóveda se bloqueaba y el registro fallaba sin decir nada). Ahora cualquier fallo muestra su motivo.

### 🧪 Pruebas
- Nueva prueba E2E: con la Bóveda creada se borran los datos de la app; al configurarla aparece «Bóveda anterior encontrada» y se abre con su contraseña.
- Nueva prueba E2E: un `AndroidManifest.xml` protegido (nombres de atributos borrados, relleno, atributos de 24 bytes) se abre en el editor con sus nombres reales.
- Probado en un móvil real (HyperOS): sin huella registrada, la Bóveda ahora lo dice en lugar de fallar.

# OpenManager v3.2.1: manifiestos protegidos y firma/protección del APK como en MT

### 🛡️ Manifiestos protegidos (reportes de Valknut)
- Algunos protectores dejan el `AndroidManifest.xml` con trucos que Android acepta: nombres de atributos borrados o cambiados en la tabla de cadenas, relleno antes de los atributos, registros de atributo más largos y cabeceras de etiqueta ampliadas. El visor/editor del manifiesto mostraba nombres basura (`android:???="…"`, `attr4=""`) y al guardar salía «name expected». Ahora el decodificador lee las etiquetas como lo hace Android (tamaño de cabecera, inicio y tamaño de los atributos) y nombra cada atributo del sistema por su **ID de recurso**, así que el manifiesto se ve igual que el original y se puede volver a compilar.
- **Edición rápida / AntiSplit** sobre esos APK: al reescribir el manifiesto quedaban atributos fuera de su etiqueta y Android rechazaba el APK. Ahora se normaliza el formato de los atributos antes de escribir.

### ✍️ Firma y protección en el diálogo del APK (reportes de 默默 y Valknut)
- La fila **Firma** decía «Sin firmar» en APKs firmados (cuando Android no podía verificarlos devolvía 0 firmantes). Ahora, como MT Manager, muestra los esquemas que trae el archivo (**V1 + V2 + V3 / V3.1**) y, si la firma no es válida en este móvil, lo indica con «(verificación fallida)».
- Al comparar con la app instalada se usa el certificado leído del propio APK, así que vuelve a avisar de **«Otra firma»** y a ofrecer desinstalar/clonar al instalar un APK firmado con otra clave.
- La fila **Protección** ya no dice siempre «No detectada»: reconoce **PairIP (Google)**, 360 Jiagu, Tencent Legu, Bangcle, SecNeo, Ijiami, Baidu, Alibaba, NetEase Yidun, DexProtector, AppSealing, Kiwisec, Virbox, Promon y Appdome por sus bibliotecas y archivos.

### 🧪 Pruebas
- Nuevas pruebas unitarias con manifiestos protegidos (nombres borrados, relleno, atributos de 24 bytes, cabecera ampliada): se decodifican igual que el original, se vuelven a compilar y la edición rápida escribe atributos válidos.
- Nuevas pruebas del inspector de firmas (esquemas, certificado igual al de apksig, PairIP) y nueva prueba E2E del diálogo del APK (esquemas en vez de «Sin firmar», sin aviso falso de otra firma, PairIP y verificación fallida en un APK modificado).

# OpenManager v3.2.0: Bóveda oculta para vídeos cifrados (.om4), menos CPU y editor más estable

### 🔐 Bóveda
- Nueva **Bóveda oculta** para vídeos: no aparece en ningún menú. Sus ajustes se abren **manteniendo pulsado «Información» en Ajustes durante 7 segundos** (vibra al abrirse). Ahí se configura, se elige cómo desbloquearla y qué entradas secretas usar para abrirla después.
- Desbloqueo con **contraseña/PIN**, **solo huella** o **huella con contraseña de respaldo**. No se guarda ninguna contraseña: la clave maestra se deriva con **Argon2id** (64 MiB) en Rust y, para la huella, se envuelve con una clave de Android Keystore que solo funciona tras autenticarse.
- **Formato .om4** (motor nuevo `om-vault` en Rust): cifrado **XChaCha20-Poly1305 en bloques de 64 KB**, con nonce por bloque y cabecera autenticada (tamaño, nombre y miniatura cifrados). Los archivos tienen nombres aleatorios y la carpeta lleva `.nomedia`.
- **Reproducción sin descifrar a disco**: el reproductor lee el vídeo por rangos desde los bloques cifrados, así que saltar a cualquier punto es instantáneo y nunca queda un `.mp4` descifrado.
- **Compresión inteligente al importar**: los vídeos H.264 (u otros códecs antiguos) pesados se recodifican a **HEVC con el codificador por hardware** si el móvil lo tiene, y solo se conserva si ahorra al menos un 15 %. Los HEVC/AV1 se cifran tal cual. La copia temporal se borra al terminar.
- Dentro: **+** para importar uno o varios vídeos (opción de borrar los originales), lista con nombres y miniaturas descifrados solo en memoria, tocar para reproducir y pulsación larga para **Exportar a MP4 / Renombrar / Eliminar**.
- Se **bloquea sola** al salir (las claves se borran de la memoria) y todas sus pantallas usan **FLAG_SECURE** (sin capturas ni vista previa en recientes).
- En Archivos normal nada cambia: tocar un vídeo solo lo reproduce.

### 🌡️ Menos CPU (el móvil se calentaba)
- Medido en el emulador con una sonda nueva que mide la CPU de cada hilo de OpenManager en cada pantalla, en reposo, al desplazar y en segundo plano. En reposo el explorador, los ajustes, el editor y el reproductor en pausa ya estaban prácticamente a 0 %. Los consumos estaban en dos sitios:
  - **Miniaturas**: al abrir una carpeta con muchos vídeos se extraían decenas de fotogramas a la vez (hasta 64 hilos, un decodificador cada uno). Ahora se cargan 4 a la vez y se decodifican de 2 a 4 según los núcleos. Las de las filas que ya pasaron se cancelan mientras esperan. Pico de hilos: 66 → 37.
  - **Procesos en ejecución**: con root o Shizuku cada lectura lanza `dumpsys`, `ps` y lee `/proc` de todos los procesos. Sigue refrescando cada 2,5 s mientras la usas, pero si la dejas quieta pasa a 5 s y luego a 10 s, y vuelve a 2,5 s en cuanto la tocas. La memoria de todos los procesos (lo más pesado) se lee cada 20 s en vez de cada 10 s. En reposo: 9,5 % → 5,6 % de CPU.

### ✍️ Editor de texto: guardar mientras escribes
- Cada vez que se guardaba, el editor volvía a decodificar y colorear **el archivo entero**, se ocultaba un momento y **reemplazaba el texto**: lo escrito mientras se guardaba se perdía, el cursor y el deshacer se reiniciaban y editar rápido podía cerrar la app (reportes de Valknut). Ahora el texto del editor se queda como está y no se vuelve a procesar nada.
- Si escribes mientras se guarda, el archivo sigue marcado como modificado (antes se marcaba como guardado aunque esos cambios no estuvieran en el archivo).

### 🧪 Pruebas
- Nueva sonda de CPU por pantalla y por hilo (`tools/cpu-probe.sh`).
- Nueva prueba E2E: escribir mientras se guarda un archivo de 4 MB, 6 veces seguidas, sin perder ninguna edición y sin cierres.
- 3 pruebas del motor en Rust (ida y vuelta, lecturas aleatorias, manipulación, truncado, claves equivocadas, otra bóveda, renombrar, cambio de contraseña).
- Nueva prueba E2E de la Bóveda: importación (recodifica a HEVC si hay codificador; si no, cifra el vídeo tal cual sin gastar tiempo en otro códec), archivo .om4 sin restos legibles, entradas secretas, contraseña incorrecta rechazada, reproducción y salto dentro del vídeo cifrado, bloqueo al salir y FLAG_SECURE.

# OpenManager v3.1.3: vídeos reconocibles y más pruebas de Apktool

### 🎬 Vídeos con miniatura
- Las miniaturas de los vídeos llevan una pequeña marca de ▶ en la esquina, para no confundirlos con fotos (reporte de Valknut). Si el vídeo no tiene miniatura, se ve su icono de vídeo como antes.

### 🧪 Pruebas
- Nueva prueba automática de **Apktool** de principio a fin: descompila un APK real, añade un XML en `res/raw` con `tools:keep` (el caso que fallaba a Vitali en 3.0.1, corregido desde 3.0.7), recompila, firma y comprueba el APK con `apksigner` y `aapt2`.
- Nueva prueba de que los **archivos ocultos** se ven atenuados (3.1.2, petición de 默默).

# OpenManager v3.1.2: búsqueda, tamaño de carpetas y duplicados en Rust; arranque más rápido

### ⚡ Recorrer carpetas desde código nativo (petición de a284)
- **Buscar**, el **tamaño de una carpeta** en Propiedades y el **buscador de duplicados** ya recorren las carpetas con el motor en Rust (om-extract):
  - lee cada carpeta con `getdents64` en bloques de 64 KB (Android pide unos 4 KB cada vez) y, cuando necesita el tamaño, usa `fstatat` relativo a la carpeta ya abierta;
  - la búsqueda por nombre no consulta los atributos de cada archivo: el tipo viene con el nombre;
  - varias carpetas se leen a la vez, porque en el almacenamiento compartido (FUSE) el tiempo se va en esperar, no en el procesador;
  - los enlaces simbólicos no se siguen (sin bucles ni salir de la carpeta).
- Si la carpeta no se puede leer así (por ejemplo, red o rutas que necesitan root), se usa el método anterior.

### 🧬 Duplicados con XXH3 y BLAKE3
- La primera criba (los primeros y últimos 16 KB) usa **XXH3** y la confirmación del archivo completo usa **BLAKE3** (con NEON en ARM) en vez de SHA-256, repartiendo los archivos entre varios núcleos.
- Mismo resultado que antes: conserva el más antiguo de cada grupo y marca las copias.

### 🚀 Baseline Profile
- La app incluye un perfil de arranque (Baseline Profile + `profileinstaller`), para que Android compile por adelantado el código que se usa al abrir la app y en las primeras pantallas.
- Medido en el emulador de CI (8 arranques en frío por caso, mediana): **1194 ms → 1061 ms (~11 % menos)** frente a la misma app solo con los perfiles de las librerías. El perfil se graba de nuevo con `tools/baseline-profile.sh` (rama `profile/**`).

### 🎨 Interfaz
- La flecha de volver del **editor DEX** y del editor de clases ya se ve con el tema claro / Material 3 (era blanca sobre blanco; reporte de 默默). Lo mismo en los editores ARSC, HEX y el visor DOCX.
- Los **archivos y carpetas ocultos** (`.nombre`) se muestran atenuados, como en MT Manager (petición de 默默).

# OpenManager v3.1.1: diccionarios MDict (.mdx / .mdd)

### 📚 Extraer y crear diccionarios MDict (petición de song shougen)
- **Extraer** ya aparece en los archivos **.mdx** y **.mdd**, y lo hace el motor en Rust (om-extract):
  - un .mdx se convierte en `nombre.txt` con el formato de MdxBuilder (línea de palabra, HTML, línea `</>`), más `nombre.title.html` y `nombre.description.html`;
  - un .mdd se convierte en sus archivos (imágenes, sonidos, CSS…) con sus carpetas.
  - Admite las versiones 1.2 y 2.0, UTF-8, UTF-16, GBK/GB18030 y Big5, bloques zlib, LZO y sin comprimir, y el índice «cifrado» (`Encrypted="2"`). Los diccionarios protegidos con código de registro y el formato 3.0 muestran un aviso.
  - Se extraen en `nombre_mdx` / `nombre_mdd` (un diccionario suele traer los dos), y las rutas peligrosas (`\..\..\`) nunca se escriben.
- **Crear archivo → MDict** hace el camino inverso: un `.txt` de MdxBuilder crea un **.mdx** (usa `nombre.title.html` / `nombre.description.html` si están al lado) y los archivos y carpetas seleccionados crean un **.mdd**.
- Probado contra las herramientas de referencia (readmdict / writemdict) y con un diccionario real (Oxford Dictionary of English).

# OpenManager v3.1.0: ZIP en paralelo con Rust, búsqueda HEX más rápida y caza de errores

### ⚡ Crear .zip con el motor Rust (om-extract)
- «Crear archivo» en **.zip sin contraseña** ya no usa libarchive (un solo núcleo): el motor en Rust reparte los archivos entre hasta 4 núcleos, cada uno comprime su parte con zlib-rs, y al final las partes se unen sin volver a descomprimirlas.
- Respeta el nivel de compresión elegido (Almacenar … Ultra), guarda carpetas vacías, permisos y fechas, y al cancelar no deja archivos a medias.
- Los .zip con contraseña (AES), .7z y .tar.xz siguen con libarchive. Se puede desactivar con el ajuste «Extracción rápida (nativa)».

### 🔎 Editor HEX
- «Buscar» y «Buscar todo» usan Boyer–Moore–Horspool: después de un fallo saltan hasta la longitud del patrón en vez de avanzar byte a byte, mucho más rápido en archivos grandes con patrones de varios bytes.

### 🔤 Visor de fuentes
- Nuevo campo de **texto editable** para ver tu propio texto con la fuente (como en MT y NP), con control de **tamaño** (12–96 sp), y una muestra de chino, japonés, coreano, cirílico, griego y árabe.

### 📋 Lista de archivos
- El tamaño de los archivos ya no queda pegado al borde derecho del panel.

### 🐞 Pruebas y caza de errores
- Nueva prueba automática «monkey»: 4000 toques, deslizamientos y teclas al azar dentro de la app en cada build, para encontrar cierres inesperados y bloqueos (ANR).
- Prueba que compara el .zip de Rust con el de libarchive sobre los mismos archivos (tiempo y contenido).

# OpenManager v3.0.9: Iconos de APK, niveles de compresión y menú flotante del editor

### 📦 Iconos de los APK
- Cada APK de la lista muestra el **icono de su app** también en el modo «Solo iconos vectoriales» (el de Ultra RAM). Antes todos los APK se veían con el mismo icono genérico y no se distinguían en Descargas. Las fotos, vídeos y PDF siguen sin miniatura en ese modo.

### 🗜️ Niveles de compresión
- El diálogo «Crear archivo» tiene un nuevo desplegable **Nivel de compresión**: Almacenar (sin comprimir), Más rápido, Rápido, Normal, Máximo y Ultra, como en MT/MP Manager. Funciona con .zip, .tar.xz y .7z y recuerda el último nivel elegido.
- «Normal» es el nivel de siempre, así que los archivos salen igual que antes si no lo cambias. En .tar.xz y .7z, «Ultra» usa el nivel 9 solo si el teléfono tiene 6 GB de RAM o más (necesita unos 670 MB); si no, usa el 7.

### ✏️ Menú flotante del editor
- Al seleccionar texto, el menú flotante del editor tiene, además de Seleccionar todo, Copiar, Pegar y Cortar: **Eliminar, Compartir, Traducir, Comentar/descomentar, Abrir enlace** (solo si lo seleccionado es una URL) y **Personalizar menú**, como en MT Manager.
- «Personalizar menú» deja elegir qué botones se muestran; la elección se recuerda.
- «Traducir» envía el texto a tu app de traducción (Google Translate, DeepL…) igual que el menú de selección de Android.

### 🛡️ APK protegidos
- **Edición rápida** ya no falla con «Resource id string item is already linked» en APK con el manifiesto protegido (mapa de IDs de recurso más largo que sus cadenas): el mapa se reconstruye antes de editar y de escribir.
- **Guardar un XML editado dentro de un APK** ya no falla con «Offset … is out of range» cuando su `resources.arsc` está protegido: el XML se compila con los recursos del sistema (atributos `android:` y referencias `@android:`) y `resources.arsc` se deja como está.

# OpenManager v3.0.8: Iconos Material, Material You y Lineal (Lucide)

### 🎨 Nuevos estilos de iconos
- **Carpetas y archivos → «Material»**: carpetas planas en ámbar mate, sin brillos 3D, y todos los archivos sobre la misma hoja con el pictograma de su tipo y un badge discreto con la extensión (APK, ZIP, SH, SO, DEX, XML…).
- **Carpetas y archivos → «Material You»**: igual, pero las carpetas toman el color de tu fondo de pantalla (Monet, Android 12 o superior). En versiones anteriores se ven en ámbar.
- **Iconos de la app → «Lineal»**: la barra lateral y la barra inferior con iconos de línea limpios de [Lucide](https://lucide.dev), todos con el mismo trazo de 2 dp, en el color de acento del tema.
- Los iconos vienen de un set open-source profesional (Lucide, licencia ISC), no están dibujados a mano. El aviso de licencia está en Acerca de → Licencias.
- Se eligen en Ajustes → Apariencia, igual que los demás estilos.

### 🧰 Herramientas de APK
- **Clonar APK (instalar junto al original)**: nueva opción en las funciones del APK. Propone un paquete libre (`paquete.clone`, `.clone2`…) y un nombre con número («App (2)»), renombra providers, permisos propios y taskAffinity para que no choquen, y firma la copia. El clon se instala al lado de la app original.
- **Quitar info de depuración**: reescribe todos los DEX del APK sin números de línea, nombres de variables y parámetros ni nombres de archivo fuente (como hace R8 en una release). El código no cambia, el APK queda más pequeño y se guarda una copia firmada `*_nodebug.apk`.

# OpenManager v3.0.7: Extractor nativo en Rust y OpenManager en el selector de archivos

### ⚡ Extracción nativa (om-extract, Rust)
- Nuevo motor de extracción en Rust para **ZIP, tar, tar.gz, tar.bz2, tar.xz, tar.zst y 7z**. Los demás formatos (RAR, etc.) siguen con el extractor clásico.
- **ZIP en paralelo**: lee el directorio central una sola vez y descomprime varios archivos a la vez (hasta 4 hilos) con lecturas `pread`, sin bloqueos; deflate va con zlib-rs.
- Los formatos de flujo (tar y comprimidos, 7z) se leen en streaming con búferes de 256–512 KB, sin cargar archivos enteros en memoria.
- Cada carpeta se crea una sola vez y el progreso se informa en lotes cada 80 ms.
- **Seguridad**: nunca escribe entradas con `..`, rutas absolutas ni symlinks que salgan de la carpeta (anti Zip Slip); avisa cuántas omitió. Comprueba el espacio libre antes de empezar.
- **Cancelar** detiene la extracción al momento y borra la carpeta a medio hacer.
- **Con root**: si el archivo o la carpeta están en el almacenamiento interno, extrae directo en `/data/media`, saltando la capa FUSE de Android. Después restaura propietario, permisos y etiqueta SELinux, y avisa al escáner multimedia una sola vez.
- Ajustes → General: «Extracción rápida (nativa)» y «Extraer como root en el almacenamiento interno» (ambos activados).

### 📂 OpenManager en el selector de archivos de Android
- Cuando una app pide elegir un archivo o foto, OpenManager aparece en el selector del sistema («Archivos») y **tocarlo abre OpenManager** para elegir desde su interfaz (antes se navegaba dentro de «Archivos»). Los dos paneles sirven para elegir, y si la app permite varios archivos, el botón ✓ los devuelve juntos.

### 🛠️ Recompilar APK
- Los archivos de `res/raw` (por ejemplo `firebase_common_keep.xml` con `tools:keep`) se copian tal cual en vez de compilarse: la recompilación ya no falla con «Unknown attribute name 'tools:keep'».
- Si un smali no se puede ensamblar, la recompilación se detiene con el error y el nombre del DEX, en vez de generar un APK sin `classes.dex` que no arranca.

# OpenManager v3.0.6: Estilo «Simple» para los iconos de la app

### 🎨 Iconos de la app
- Nuevo estilo **Simple** en **Ajustes → Apariencia → Iconos de la app**: los mismos iconos y colores de siempre, con la insignia como un cuadrado de esquinas un poco redondeadas y un degradado suave (algo más clara arriba) en lugar del círculo.
- Sigue los colores del tema (claro, oscuro, AMOLED) igual que el clásico.

# OpenManager v3.0.5: Seleccionar del mismo tipo y actualizaciones sin descargas rotas

### ☑️ Selección
- Nuevo **Seleccionar del mismo tipo** en el menú ⋮ de la barra de selección, como en MT Manager: añade a la selección todos los archivos con la misma extensión que los ya marcados (sin distinguir mayúsculas). Si hay una carpeta marcada, añade las carpetas.

### 🔄 Actualizaciones
- Justo después de publicar una versión, la app podía ofrecerla antes de que su APK terminara de subirse, y la descarga fallaba. Ahora, cuando GitHub limita la consulta normal y se usa el feed de versiones, solo se ofrece una versión cuyo APK ya está disponible; si no, se ofrece la anterior.

# OpenManager v3.0.4: Iconos de la app dibujados de verdad, carpeta 3D nueva y estilo Escritorio

### 🎨 Iconos de la app (barra lateral y barra inferior)
- En **3D** y **Moderno** cada entrada de la barra lateral tiene ahora su propio icono dibujado, no el mismo símbolo sobre una ficha: un teléfono para Raíz, una tarjeta SD, una bandeja de descargas, una carpeta con Android, el robot de Apktool, cuatro fichas de colores para Aplicaciones, un chip para Apps en ejecución, un bloc con lápiz, una ventana de terminal, un globo para Conexiones y una papelera.
  - **3D**: a todo color, con volumen, sombra y brillo.
  - **Moderno**: contorno redondeado con relleno suave.
- Los botones de la barra inferior (atrás, adelante, nuevo, intercambiar paneles e inicio) también tienen su versión 3D y Moderna.
- Son iconos vectoriales como los demás: no se dibuja nada al vuelo ni gastan más memoria.

### 📁 Iconos de carpetas y archivos
- **Carpeta 3D nueva**: amarilla, más profunda, con hojas dentro, la tapa delantera inclinada hacia ti, brillo y sombra. La carpeta «..» es azul con su flecha.
- **Nuevo estilo «Escritorio»**, al estilo de Windows 11: carpetas amarillas y hojas blancas con la esquina doblada; el tipo se ve con una etiqueta de color (PDF, APK, DOC…) o un pictograma de color.

# OpenManager v3.0.3: Desinstalar apps vuelve a funcionar

### 📱 Aplicaciones
- **Desinstalar app** no hacía nada en Android 9 y posteriores: tras las dos confirmaciones no aparecía el diálogo del sistema. Faltaba el permiso que Android exige para abrirlo (`REQUEST_DELETE_PACKAGES`); ahora el diálogo sale, también al desinstalar desde la ventana de un APK.
- Si el diálogo del sistema no puede abrirse, la app se desinstala con root o Shizuku cuando están disponibles; si no, se avisa en lugar de no hacer nada.
- Al volver del diálogo, la lista quita la app desinstalada sin tener que refrescar.

### 🎨 Iconos
- La flecha de volver de la barra superior mantiene el color del tema en todos los estilos de iconos (en 3D salía ámbar).

# OpenManager v3.0.2: Tres estilos para los iconos de la app

### 🎨 Iconos de la app: Clásico, 3D y Moderno
- Nuevo ajuste en **Ajustes → Apariencia → Iconos de la app (barra lateral y botones)**:
  - **Clásico** (por defecto): las insignias redondas de siempre.
  - **3D**: cada icono de la barra lateral va sobre una ficha de su propio color, con degradado, brillo arriba, borde y sombra; los botones de la barra inferior y de la de selección, sobre fichas con relieve del color de acento.
  - **Moderno**: fichas suaves con bordes redondeados y el icono del color de su ficha; los botones de abajo, sobre una píldora tonal.
- Cada elemento de la barra lateral (Raíz, Almacenamiento, Descargas, Apktool, Apps, Editor de texto, Terminal, Conexiones, Papelera…) tiene su color, para reconocerlo de un vistazo.
- No añade imágenes ni carga nada nuevo: se dibuja con formas sobre los mismos iconos, una vez por cambio.

### ⚡ Rendimiento y estabilidad
- Probado en el emulador: abrir y cerrar la barra lateral va igual de fluido en los tres estilos, y 30 cambios de estilo seguidos mientras se abre y cierra no cierran la app.

# OpenManager v3.0.1: Apktool reconstruye sin tocar el código que no editaste

### 🛠️ Apktool
- Al recompilar un proyecto sin haber editado ningún smali, el `classes.dex` original vuelve al APK tal cual, byte a byte, como hacen apktool y MT Manager. Antes se reensamblaba siempre, y una app que comprueba su propio dex (o que lleva datos cifrados ligados a él) se cerraba al abrirla tras una simple recompilación.
- Si editaste el smali, el dex nuevo se escribe en el mismo formato que el original: una app para Android antiguos sigue funcionando en Android 10 y anteriores (antes salía siempre en formato 040, que esos Android no cargan).
- Si el smali editado necesita instrucciones más nuevas que el dex original, se prueban primero los formatos 038 y 039 antes que el 040 («Dex version 040 is not supported» en Android 10 y anteriores).
- Si se acaba la memoria al ensamblar el smali, se avisa con un mensaje en lugar de reintentarlo tres veces más y cerrar la app.

### 🛠️ Correcciones
- La lista de archivos ya no parpadea al deslizar: un archivo cuya miniatura no se puede hacer (un audio sin carátula, una imagen dañada) ya no vuelve a intentarlo cada vez y muestra directamente su icono.
- Comparar archivos: al soltar el dedo sobre el mapa de cambios, la lista va justo a ese punto; arrastrar hasta abajo llega siempre a la última línea y hasta arriba a la primera.


# OpenManager v3.0.0: Tres estilos de iconos

### 🎨 Iconos de carpetas y archivos: Clásico, 3D y Papel
- Nuevo ajuste en **Ajustes → Apariencia → Iconos de carpetas y archivos**, con tres estilos:
  - **Clásico** (por defecto): las insignias de siempre, como MT Manager.
  - **3D**: fichas con degradado, brillo superior, borde de luz y sombra suave; las carpetas son carpetas en 3D con una hoja dentro.
  - **Papel**: hojas con la esquina doblada y una etiqueta de color con la extensión (APK, PDF, DEX, XML…) o un pictograma; las carpetas, planas en dos tonos.
- El estilo cambia carpetas, archivos de todos los tipos, la fila «..» y la carpeta grande de la vista en cuadrícula.
- El botón de ir atrás de la barra superior toma el color del estilo: ámbar en 3D y turquesa en Papel (en Clásico sigue igual).
- Todos los iconos están dibujados desde cero. En Android 6 el estilo 3D se ve sin degradados.

### 🛠️ Correcciones
- Un audio sin carátula, o una imagen o un vídeo que no se puede leer, mostraba un cuadro negro en la lista: ahora se ve el icono de su tipo.
- Comparar archivos: arrastrar el mapa de cambios hasta abajo vuelve a llegar al final del archivo.

### ⚡ Rendimiento y estabilidad
- Probado en CI: desplazarse por una carpeta de 2400 archivos va igual de fluido en los tres estilos (fotogramas lentos y percentil 90 comparados con Clásico) y cambiar de estilo 24 veces seguidas mientras se desplaza la lista no cierra la app.

# OpenManager v2.0.64: Abrir por defecto con una pulsación larga y comparar más fino

### 📂 Abrir con…: mantener pulsado para usarlo por defecto (como MT)
- En «Abrir con…», mantén pulsada una herramienta y elige «Usar por defecto para archivos .ext». Desde entonces, tocar un archivo de ese tipo lo abre directamente con ella.
- La herramienta por defecto aparece marcada con ✓; para quitarla, mantenla pulsada otra vez y elige «Dejar de abrir los archivos .ext con esto».

### 🔍 Comparar archivos
- El deslizador gris del mapa de cambios ahora sigue al dedo: antes la lista saltaba pero el deslizador se quedaba donde estaba.
- Comparar DEX: la lista de clases también tiene el mapa de cambios (verde añadida, rojo quitada, ámbar cambiada) y cada clase se muestra completa, con su smali entero, como MT.
- En la lista de clases ya no se ofrecen «Lado a lado» y «Ajustar líneas», que no hacían nada ahí: aparecen al abrir una clase.

### 📱 Apps
- Una app que Android tiene como «desactivada hasta que se use» (`enabled=4` en `dumpsys`) se indica así, en vez de solo «Desactivada». Ese estado lo pone Android u otra app, no la copia de seguridad.

# OpenManager v2.0.63: Comparar como MT y apps recompiladas que arrancan

### 🧰 Apktool: la app recompilada ya no se cierra al abrirla
- Al descompilar se conservaba todo menos `META-INF/`: se perdían `META-INF/services` (los registros de `ServiceLoader`, que usan Kotlin coroutines y muchas librerías) y la app recompilada, aunque no se tocara, se cerraba al arrancar. Ahora se conserva `META-INF` (menos la firma antigua).
- Las entradas que el APK original guardaba sin comprimir siguen así, y las librerías nativas (`.so`) van siempre sin comprimir: con `extractNativeLibs="false"`, lo normal hoy, Android las carga directamente del APK.
- Probado en CI: una app con `META-INF/services` y una librería nativa se descompila, se recompila, se firma, se instala y arranca.

### 🔍 Comparar archivos como MT Manager
- Se muestra el archivo completo (antes solo los cambios con 3 líneas alrededor).
- Una línea reemplazada se ve como **cambiada** (ámbar) y se marcan los caracteres que difieren.
- **Mapa de cambios** en el borde derecho: verde añadido, rojo quitado, ámbar cambiado. Al desplazarte aparece un deslizador que se oculta solo; arrastrando sobre el mapa recorres un archivo largo al instante.

# OpenManager v2.0.62: Tema del sistema e iconos sin borde

### 🎨 Tema
- Mientras no elijas un tema, OpenManager **sigue el del sistema**, como MT Manager: claro en un teléfono en modo claro y oscuro en uno en modo oscuro (antes empezaba siempre en oscuro). Si ya elegiste uno, se mantiene.

### 🧰 Apktool
- Más memoria para compilar APK grandes: OpenManager pide el heap grande de Android (en muchos teléfonos 512 MB en vez de 256 MB), como MT Manager. Un usuario tenía un cierre por falta de memoria al compilar en un Redmi Note 9 Pro.
- Si aun así falta memoria al ensamblar un dex, la compilación se detiene y lo dice, en vez de reintentarlo tres veces más hasta que la app se cierra.

### 🖼️ Iconos
- Los iconos de APK en la lista ya no tienen **borde negro** (tema claro) ni marco: el fondo oscuro de las miniaturas de fotos asomaba por los bordes transparentes del icono.

# OpenManager v2.0.61: La regla «Bloquear» del script no se puede esquivar

### 🛑 Bloquear borrados de verdad (con y sin root)
- Con la regla del script en **Bloquear**, sobrescribir o vaciar un archivo existente cuenta como borrarlo: `cp /dev/null archivo`, `truncate -s 0`, `mv -f` sobre un archivo, `dd of=archivo` y `> archivo` quedan bloqueados.
- `cp /dev/null` ya no se registraba como «Este script tiene los borrados permitidos»: copiar a un nombre nuevo sale como «Cambia archivos sin borrar ni reemplazar ninguno» y lo que borra o reemplaza sigue la regla del script.
- `printf '…' | sh -s` (y `… | sh`) ya no sale de la protección: el código que llega por la tubería se ejecuta con la guarda cargada.

### 🔒 Rutas absolutas y binarios estáticos
- `/system/bin/rm`, `/system/bin/toybox unlink`, Python, binarios compilados o estáticos: un script con regla **Bloquear** se ejecuta bajo **om-sentinel** (seccomp + ptrace), que ve las llamadas reales al kernel de todos sus procesos. Funciona **sin root** (una app puede vigilar sus propios procesos) y con root.
- Con root, **Preguntar** también pasa por om-sentinel: lo que la guarda de la terminal no ve se pregunta igual, y lo que ya permitiste no se vuelve a preguntar.
- Cada bloqueo aparece en **Actividad** con el programa real y la llamada (`/system/bin/rm -f f5 [unlinkat …]`); los de DFRoot/Dead Man de om-sentinel también.
- **Llamadas al sistema**: con om-sentinel la sección muestra recuentos **exactos** de las llamadas que cambian archivos, en todos los procesos del script (antes era un muestreo de `/proc`).
- Si el teléfono no permite la vigilancia, el script se ejecuta con la guarda de la terminal, como antes.

# OpenManager v2.0.60: DFRoot y Dead Man vigilan la ejecución real de los scripts

### 🛡️ om-sentinel: protección en tiempo real, no solo leyendo el texto
- Con root y **DFRoot** o **Dead Man** activos, los scripts y binarios se ejecutan ahora bajo **om-sentinel**, un supervisor nativo (Rust, seccomp + ptrace) que vigila **las llamadas al kernel que hace el programa de verdad**, no el texto del script.
- Da igual cómo esté escrita la orden: comillas (`r'm'`), variables, base64 + `eval`, código descargado, Python, Perl, un binario compilado, un proceso en segundo plano o un enlace de `/sdcard` a `/system`. Lo que cuenta es la ruta real (con la carpeta actual y los enlaces resueltos).
- **DFRoot**: se rechaza borrar, escribir, mover, cambiar permisos o crear archivos en el sistema y el arranque, escribir particiones, montar, reiniciar y cargar módulos del kernel.
- **Dead Man**: se rechaza borrar el sistema y escribir particiones; modificar un archivo del sistema sigue permitido.
- Los atajos para saltárselo (`io_uring`, `ptrace`, escribir en la memoria de otro proceso) también se rechazan.
- El programa recibe «Operation not permitted» y sigue; en la terminal aparece `[OpenManager] Blocked unlinkat /system/… (DFRoot)` una vez por cosa. Lo que pasa en tu almacenamiento no se toca ni se ralentiza de forma apreciable.
- Funciona en ARM de 64 y 32 bits (y en x86 para emuladores), también con programas de 32 bits en teléfonos de 64. Si el supervisor no puede arrancar, el script se ejecuta como antes con la guarda y el cinturón.
- La auditoría estática queda como **información** antes de ejecutar; quien decide es lo que el script hace.

# OpenManager v2.0.59: Scripts sin falsas alarmas de DirtyFlag e iconos de carpetas de apps

### 🛡️ DirtyFlag / DFRoot ya no salta con scripts normales
- Con root y la protección DFRoot activa, **cualquier** script mostraba «DirtyFlag Protection» al ejecutarse: la comprobación leía la orden con la que la propia app lanza el script (`chmod … /storage/…; /system/bin/sh …`) como si fuera un `chmod` sobre `/system`. Ya no.
- La comprobación previa de DFRoot y la auditoría leen ahora el script **como lo lee la shell**: comillas, variables (`FILE="$DIR/x.txt"`), `$(…)`, heredocs, `su -c`, `sh -c`, `eval`, tuberías, `case` y funciones. Cada orden se juzga por lo que toca de verdad.
- Un script que solo crea o borra sus archivos en el almacenamiento **ya no es un riesgo**: la auditoría lo muestra aparte, en «📂 Solo en tu almacenamiento, no es un riesgo», y no aparece el aviso previo.
- Nombrar una ruta en un `echo`, en un comentario o leer `/system` tampoco cuenta.
- Sigue detectando lo peligroso aunque esté escondido: `r'm' -rf "$T/app"` con `T=/sys"tem"`, `${IFS}`, `$'\x72\x6d'`, `echo 'rm -rf /system' | sh`, `su <<EOF`, enlaces de `/sdcard` a `/system`, `cd / && rm -rf *`, `dd` a particiones, remount, reboot, código en base64 o descargado que se ejecuta.
- Lo que la auditoría llama ahora «Cambios en el sistema» y «Borrados fuera del almacenamiento» se corresponde con eso.

### 📁 Carpetas de apps
- Las carpetas con nombre de app (`com.xbrowser.play`, `com.huawei…`) mostraban el icono de la app en lugar del de carpeta y se confundían con las APK. Ahora llevan el **icono de carpeta con la app en pequeño en la esquina**, como en MiXplorer.

# OpenManager v2.0.58: Comparar DEX, Modo traducción JSON y Diagnóstico de Shizuku

### 🔍 Comparar DEX y APK
- Al comparar dos `.dex` (o dos APK, con todos sus DEX) se listan las clases **añadidas (+), eliminadas (−) y cambiadas (~)**; al tocar una se ve su diff en smali.
- Por defecto se ignora la información de depuración (`.line`, `.local`, `.source`) y las etiquetas no dependen de la posición del código: una recompilación que solo mueve números de línea no aparece como cambio (la queja más repetida de otros comparadores). Se puede desactivar en el menú.
- Para todas las comparaciones (texto y DEX): vista **unificada o lado a lado** (se recuerda la última), **ajustar líneas** sí/no, **copiar todo**, mantener pulsada una línea o una clase para copiarla y **exportar** el diff eligiendo la carpeta.

### 🌐 Modo traducción para JSON
- En el editor, con un `.json` abierto: menú → **Modo traducción**. Lista cada texto con su clave; tócalo para traducirlo y **OK, siguiente** pasa al próximo.
- Puedes elegir el **archivo del idioma original** (por ejemplo `en.json`) para ver el texto a traducir al lado y filtrar **solo sin traducir**.
- Al aplicar solo cambian los valores traducidos: claves, orden, espacios y escapes del resto quedan igual byte a byte. Se guarda como siempre desde el editor (también con root o dentro de una APK).

### 🩺 Diagnóstico de Shizuku
- **Ajustes → Diagnosticar Shizuku** (y en el diálogo de estado de root/Shizuku): comprueba de verdad, paso a paso, si Shizuku está instalado, el ajuste de OpenManager, el servicio, la versión, el permiso, una orden de prueba y el acceso a `Android/data`.
- El primer paso que falla dice cómo arreglarlo con un botón que lo hace: depuración inalámbrica en el mismo teléfono (sin PC ni segundo teléfono), el ajuste extra de Xiaomi/Redmi/POCO u OPPO/OnePlus/realme, el permiso denegado antes…
- **Copiar informe** para pegarlo en un reporte.

### 📏 Tamaño de lo seleccionado
- La barra de selección muestra el tamaño total de los archivos elegidos (**Seleccionados: 3 / 20 · 12 MB**); las carpetas se cuentan aparte para no tardar.

### 🧾 Descargas y reportes
- Cada versión publica las sumas **SHA-256** de las APK (y `SHA256SUMS.txt`) y cómo instalar si avisa Google Play Protect: circulan copias renombradas de otros gestores.
- Plantillas de GitHub en inglés y español: el reporte de fallos pide versión, teléfono, modo de acceso y el informe de Shizuku; las sugerencias enlazan a las **peticiones más votadas** (vota con 👍, las más votadas van primero).

# OpenManager v2.0.57: Guardar dentro de APKs, Firma .pk8 y Apps en ejecución

### 💾 Editar archivos dentro de una APK o ZIP
- Un archivo abierto **dentro de una APK, ZIP, JAR o AAR** (por ejemplo `AndroidManifest.xml` sin descompilar) ya se guarda dentro del archivo. Antes fallaba ("UnsupportedOperationException: WRITE") y el aviso decía que no había permiso.
- Un XML binario (el manifest, un XML de `res/`) se compila desde el texto editado con los recursos de la propia APK.
- Las demás entradas se copian tal cual (mismos bytes, misma compresión) y con el alineado de una APK.
- Al guardar dentro de una APK aparece **APK modificada · Firmar**: la firma anterior ya no coincide.
- Si un guardado falla, el aviso dice el motivo.

### 🔑 Firma con un .pk8 (como MP Manager)
- Toca un `.pk8` (o su `.x509.pem`) en el explorador → **Importar firma**: se comprueba que la clave y el certificado son pareja.
- Desde entonces, al firmar aparece **Firma importada: <nombre>** ya elegida, sin keystore, alias ni contraseñas.

### 📊 Apps en ejecución
- Solo se cargan y miden los procesos de la pestaña que estás viendo (en **Usuario**, tus apps y las de OpenManager, en lugar de los ~800 procesos del sistema); los contadores de cada pestaña siguen siendo los reales.
- Al cambiar de pestaña se recarga al momento.
- Más estable: un comando root que se queda colgado ya no congela la pantalla (8 s como máximo) y una lectura fallida mantiene la última lista en vez de cerrar la pantalla.

### 🌐 FTP anónimo
- Si dejas vacío el nombre de usuario se entra como **anónimo**, como en X-plore (issue #4); lo indica el texto bajo el campo.

### 🛠️ Apktool
- Descompilar y compilar ya no cargan en memoria entera cada entrada grande (`.dex`, `.so`, assets): se copian por partes, para no agotar la memoria con APKs grandes (los logs de un usuario mostraban cierres por falta de memoria).
- Ya no se cierra al elegir una APK estando en la carpeta raíz.

# OpenManager v2.0.56: Compilar XML editados y Reportes del Grupo

### 🛠️ Apktool: el manifest editado ya se compila
- Al editar `AndroidManifest.xml` (o un XML de `res/`) en un proyecto descompilado, la compilación lo convierte a **XML binario (AXML)**: antes se metía en la APK como texto y Android no la instalaba.
- Las referencias se resuelven con el `resources.arsc` del proyecto (`@string/…`, `@mipmap/…`) y con el framework de Android (`android:*`, `@android:style/…`).
- Si un XML tiene un error, la compilación se para y dice qué archivo falla, en vez de crear una APK que no instala.
- Probado en Android 12, 16 y 17: se descompila una APK, se cambia su `versionName` como texto, se recompila, se firma, se instala y muestra la versión nueva.

### 📝 Editor de texto
- **Guardar al salir:** si sales con cambios sin guardar, el aviso ofrece **Guardar** (guarda y cierra), además de Continuar editando y Descartar.
- **Líneas gigantes:** un archivo con una línea de cientos de miles de caracteres (JSON minificado) ya se ajusta y se puede desplazar; antes el ajuste de línea no terminaba nunca. Esos archivos se muestran sin colores.
- La etiqueta `[ABX · Solo lectura]` va delante del nombre en la barra de estado, para que no se corte.

### 📁 Explorador
- **⇄ como en MT Manager:** tocarlo lleva la otra ventana a la misma carpeta; mantenerlo pulsado abre el filtro. Intercambiar las ventanas sigue en el menú ⋮ y como acción de pulsación larga.
- **Ir a la ruta:** los accesos (Copiar, Pegar, Interna, Descargas, Android/data, Raíz, tarjetas SD, + Almacenamiento) se ven en una cuadrícula, sin deslizar.
- **Ruta de un archivo:** si escribes la ruta de un archivo, se abre su carpeta con el archivo a la vista y marcado.

### 🖥️ Conexiones (VPS)
- La notificación de una sesión SSH/Telnet dice **Conectado a** <servidor> (protocolo · usuario@host) y, si la conexión se cae, **Desconectado de** <servidor> · Toca para reconectar. Antes decía "Script finalizado exitosamente (código 0)", como si fuera una terminal local.

# OpenManager v2.0.55: Detecciones y Lector ABX

### 🕵️ Aplicaciones → ⋮ → Detecciones (privacidad)
- **Contadores reales**, sin puntaje inventado: apps con trackers (y cuántas se escanearon), apps con permisos de identidad y carpetas residuales.
- **Dispositivo (solo lectura):** modelo, huella de compilación, ID de Widevine (solo su hash), cuentas con el nombre enmascarado (root o Shizuku), otros perfiles y apps de aislamiento (Shelter, Island, Insular).
- **Escanear trackers:** busca en el código de cada app, en todos sus `classes*.dex` (APK base y splits), las firmas de 428 trackers de Exodus Privacy (lista con licencia ODbL 1.0). El resultado se guarda y solo se vuelve a escanear cuando la app se actualiza.
- **Permisos de identidad:** desde el detalle de una app (root o Shizuku) puedes bloquear con app ops el estado del teléfono, cuentas, ubicación, portapapeles y almacenamiento (`cmd appops set … ignore`), y devolverlos a su valor por defecto.
- **Carpetas residuales:** encuentra en el almacenamiento, `Android/data`, `media` y `obb` las carpetas de apps que ya no están instaladas, y las borra con confirmación.
- **Huella del navegador:** una página local, sin red, que se abre en el visor HTML de OM y muestra lo que cualquier web puede leer sin cookies (User-Agent, pantalla, fuentes, Canvas, WebGL, audio…).

### 🆔 ANDROID_ID (solo lectura)
- En Detecciones → app se muestra el ANDROID_ID que esa app recibe (root), leído de `settings_ssaid.xml`. El `userkey` nunca se muestra.
- Cambiarlo todavía **no está disponible**: se activará cuando la prueba en emulador pase en todas las versiones de Android.

### 📝 Editor de texto: archivos ABX
- Los XML binarios de Android 12+ (ABX, como `/data/system/packages.xml` o `settings_*.xml`) se abren como XML legible e indentado, en **solo lectura** (`[ABX · Read only]`).
- Probado con los archivos reales del sistema: da el mismo resultado que `abx2xml` y el archivo se reescribe idéntico byte a byte.

# OpenManager v2.0.54: Reportes del Grupo

### 📱 Aplicaciones
- **Selección múltiple:** mantén pulsada una app para empezar a seleccionar y toca otras para añadirlas. Con varias seleccionadas puedes:
  - **Extraer APK** de todas a la vez;
  - **Forzar detención**, **Desactivar** o **Activar** (con root o Shizuku);
  - **Desinstalar**, con confirmación.
- **Solo desactivadas** (⋮): lista únicamente las apps desactivadas.
- **Filas más limpias:** nombre arriba, paquete y versión abajo. El nivel de bloatware sale como una palabra de color solo en su pestaña, que ahora abre en «Recomendado». Las pestañas caben en una línea.

### 🧹 Limpiar Toasts y Diálogos
- **Mucho más rápido:** cada DEX se reescribe una sola vez en lugar de una vez por clase. Muestra el progreso («Analizando… i/n»).
- **Botón Cancelar** en el progreso: detiene la limpieza y no deja un APK a medio escribir.

### 📝 Editor de texto
- **Mostrar espacios y tabulaciones** (⋮): los espacios salen como puntos y las tabulaciones como una línea. Las estadísticas cuentan espacios y tabulaciones.

### 📁 Explorador
- Al subir de carpeta, se resalta la carpeta de la que vienes y la lista no salta.

### 🛠 Correcciones
- **Payload → elegir particiones:** ahora ocupa la pantalla completa, así que se ven todas las particiones sin tener que desplazar una ventana pequeña.

# OpenManager v2.0.53: Instalador, Ocultar Apps y Panel Lateral

### 📦 Instalador y Aplicaciones (petición del dueño)
- **Nombre del instalador** (Ajustes, con root o Shizuku): las apps que instalas desde OM pueden figurar como instaladas por cualquier tienda, no solo Google Play. Por ejemplo `com.sec.android.app.samsungapps` (Galaxy Store).
  - Si el campo está vacío, decide el interruptor «Instalar como Google Play».
  - Si el nombre no es un paquete válido, se ignora.
- **Carpeta de extracción de APK** (Ajustes): elige dónde guarda Aplicaciones → Extraer APK. Si no se puede escribir en ella, avisa y usa la carpeta predeterminada.
- **Ocultar app / Mostrar app** (`pm hide`), desde el detalle de la app, con root o Shizuku: la app sigue instalada con sus datos, pero desaparece del launcher hasta que la muestres. En la información de la app aparece «Oculta».

### 🧭 Panel lateral
- **Renombrar accesos:** mantén pulsada una entrada para cambiarle el nombre: Aplicaciones, Apps en ejecución, Descargas, Almacenamiento interno, Papelera, etc. «Nombre original» devuelve el de siempre. Terminal no se renombra, porque su pulsación larga abre las conexiones.

### 🛠 Correcciones
- Aplicaciones → Extraer APK mostraba «Extrayendo…» en español en todos los idiomas. Ahora sale traducido y dice en qué carpeta guarda.

# OpenManager v2.0.52: ADB USB Completo

### 🔌 Conexiones → ADB USB (otro teléfono con cable OTG, petición del grupo de MP Manager)
- **Archivos:** explora las carpetas del otro teléfono (empieza en `/sdcard/`).
  - **Descargar a este teléfono:** se guarda en `Download/OpenManager/ADB`.
  - **Eliminar** archivos del otro teléfono.
  - **Subir aquí:** copia uno o varios archivos a la carpeta abierta.
- **Apps:** lista las apps de usuario o las del sistema del otro teléfono. Por cada app:
  - **Abrir**;
  - **Forzar detención**;
  - **Guardar APK en este teléfono:** si la app viene en varios APK (split), los guarda todos en una carpeta;
  - **Borrar datos**, con confirmación;
  - **Desinstalar**, con confirmación.
- **Captura de pantalla** del otro teléfono: se muestra y se guarda en PNG.
- **Logcat:** guarda las últimas 3.000 líneas en un archivo y muestra el final.
- **Instalar APK:** ahora se pueden elegir varios a la vez, y da un resultado por APK.

# OpenManager v2.0.51: Control del Segundo Plano

### 🌙 Apps en ejecución: segundo plano (petición del dueño)
Necesita root o Shizuku.
- **Restringir en segundo plano:** desde el detalle de una app en ejecución. Usa la misma restricción que Android (`RUN_ANY_IN_BACKGROUND`): la app solo funciona mientras la usas. **Permitir en segundo plano** la quita.
  - OpenManager recuerda las apps restringidas y vuelve a aplicar la restricción al reiniciar el teléfono o al actualizarse, porque algunas ROM la olvidan.
  - ⋮ → **Restringidas en segundo plano** lista esas apps; desmarca una para permitirla de nuevo.
- **Hibernar:** cierra los procesos de la app que están en segundo plano y la deja en reposo hasta que la abras (`am kill` + `am set-inactive`; el reposo depende de que el teléfono tenga activo el App Standby de Android, como casi todos). Es más suave que «Forzar detención».
- ⋮ → **Cerrar apps en segundo plano:** cierra de una vez las apps de usuario en segundo plano y dice cuántas se cerraron. Nunca toca:
  - las apps en pantalla o reproduciendo;
  - el launcher;
  - el teclado;
  - OpenManager;
  - las apps de ⋮ → **Apps que nunca se cierran**.

# OpenManager v2.0.50: Debloater y Detalles de Apps como App Manager

### 🧹 Aplicaciones: debloater (petición del dueño)
- Nueva pestaña **Bloatware** en Aplicaciones con las apps del teléfono que aparecen en la lista de **Universal Android Debloater Next Generation** (UAD-ng, GPL-3.0, más de 5.000 paquetes de fabricantes, Google, AOSP y operadoras), ordenadas por nivel:
  - **Recomendado** (verde): se puede quitar sin riesgo.
  - **Avanzado** (azul): puede quitar funciones que alguien use.
  - **Experto** (naranja): solo si sabes lo que hace.
  - **Inseguro** (rojo): puede romper el sistema o el arranque.
- El menú ⋮ → **Niveles de bloatware** elige qué niveles se ven y si se muestran las apps ya quitadas.
- En el detalle de una app aparece su nivel, la descripción de la lista y de qué depende o qué la necesita.
- **Quitar para este usuario** (`pm uninstall -k --user 0`) y **Restaurar app** (`cmd package install-existing`), con root o Shizuku y con confirmación. No borra nada de la partición del sistema: la app vuelve con Restaurar o al restablecer el teléfono.
- Las apps quitadas siguen en la pestaña Bloatware marcadas como «Quitada»; las desactivadas, como «Desactivada».

### ℹ️ Detalles de una app (como App Manager)
- Nueva sección **Información**: estado (activada, desactivada, suspendida, de sistema, actualizada…), instalador, UID, proceso, código nativo (ABI), fechas de instalación y actualización, y firma SHA-256.

### 🛠 Correcciones
- **Explorador:** con archivos seleccionados, el subtítulo «Seleccionados: N / M» a veces se cambiaba solo a «Carpetas / Archivos» al actualizarse el espacio libre del disco. Ahora el contador se mantiene mientras haya selección.

# OpenManager v2.0.49: RAM Real en Apps en Ejecución

### 🛠 Correcciones
- **Apps en ejecución (reporte):** con root o Shizuku casi todas las apps aparecían usando 70–300 MB. Se mostraba RSS, que cuenta completa la memoria que todas las apps comparten (Zygote, el sistema y sus librerías), y al agrupar una app se sumaba esa memoria compartida una vez por cada proceso. Ahora se muestra **PSS**, la memoria real de cada proceso (la compartida se reparte entre quienes la usan), como en Ajustes → Memoria y `dumpsys meminfo`.
  - Con root se lee de `smaps_rollup` de todos los procesos en una sola llamada; con Shizuku, de `dumpsys meminfo`. Se mide en segundo plano cada 10–30 s para no gastar CPU en cada refresco.
  - Si un proceso no se pudo medir con PSS, la fila lo indica con «RSS», y el detalle del proceso dice qué medida es.
- **Editor de resources.arsc (reporte de usuario):** con el tema claro, los iconos de buscar y guardar salían gris oscuro sobre la barra oscura y casi no se veían. Ahora son claros.

# OpenManager v2.0.48: Copiar Texto en PDF, Editor de Código Mejorado y Correcciones

### 🛠 Correcciones y usabilidad
- **Editor DEX (reporte de usuario):** la barra superior ahora respeta la barra de estado y los recortes de pantalla (ya no queda tapada por el reloj ni las notificaciones).
- **Visor de PDF (reporte de usuario):** nuevo botón **Copiar texto** para leer, seleccionar y copiar el texto de la página actual o de todo el documento.
- **Buscador de duplicados (petición de usuario):** ahora muestra la ruta completa de cada archivo sin recortarla (y mantener pulsado la copia al portapapeles).
- **Extractor de `payload.bin` (petición de usuario):** el selector de particiones incluye buscador, resumen de tamaño seleccionado y botón **Limpiar todo / Seleccionar todo**.
- **Un panel a la vez (petición de usuario):** también puedes seleccionar archivos tocando directamente su icono (además de deslizando sobre él).
- **Navegación entre carpetas (petición de usuario):** transición suave al abrir carpetas sin que parpadee el círculo de carga en carpetas rápidas.

### ✏️ Editor de código y vista previa HTML (peticiones de usuarios)
- **Guías de indentación:** líneas verticales que conectan cada bloque de código y llaves por nivel.
- **Herramientas de código (menú ⋮):** **Alternar comentario**, **Formatear código** y **Minificar código** (JSON, XML/HTML, CSS, JS, Java/Kotlin, Smali, etc.) en un solo paso reversible con Deshacer.
- **HTML:** botón de **Vista previa web** directo desde el editor (funciona también con cambios sin guardar) y panel **Inspeccionar** (`Consola` con evaluador JS, `Elementos` DOM e `Información`) dentro del visor HTML.

# OpenManager v2.0.47: Editor HEX Fluido y DEX por Carpetas

### 🛠 Estabilidad y memoria (pruebas extremas con Ultra RAM)
- **Editor de texto:** un archivo grande quedaba tres veces en memoria (los bytes, el texto y el del editor): uno de 9 MB ocupaba ~86 MB. Ahora se sueltan las copias en cuanto el editor tiene el texto, para que los teléfonos con poca memoria no se queden sin ella.
- **Ajustes:** en Android 12 el último ajuste («Idioma») quedaba tapado por la barra de navegación; ahora se puede subir por encima.

### 🗂 Editor DEX (petición de usuario, como MT)
- **Las clases se ven como carpetas por paquete** y se navegan como archivos: tocar un paquete entra en él, «..» o Atrás sube. Los paquetes vacíos con un solo hijo se juntan (`com.google.android`) para llegar antes al código. La búsqueda sigue buscando en todas las clases.
- En el menú, «Paquetes como carpetas» vuelve a la lista plana si la prefieres.

### ⚡ Editor HEX (reporte de usuario: desplazarse iba a tirones)
- Cada fila del editor HEX se dibuja ahora directamente, sin cajas de texto ni estilos: desplazarse con el dedo o arrastrando la barra lateral por archivos enormes es mucho más fluido, sobre todo en teléfonos modestos. Se ve igual que antes (mismas columnas, colores, selección, coincidencias de búsqueda y bytes modificados).

# OpenManager v2.0.46: Un Panel a la Vez

### 🛠 Actualizaciones de la app
- Si la actualización terminaba de descargarse con la app minimizada, a veces el instalador no se abría al volver: ahora se abre siempre al volver a la app (o desde la notificación «Actualización descargada»).

### 🪟 Paneles (petición de usuarios, como X-plore)
- **Nueva opción «Un panel a la vez»** (Ajustes → Apariencia): cada panel ocupa toda la pantalla y se pasa al otro deslizando de lado sobre la lista, con una animación. Los dos paneles lado a lado siguen siendo lo normal.
- En este modo se selecciona deslizando sobre el **icono** del archivo (deslizar sobre el resto de la fila cambia de panel). Desde los bordes de la pantalla sigue abriéndose el menú lateral.

# OpenManager v2.0.45: Reproductor de Música y Actualizaciones que no se Cortan

### 🛠 Actualizaciones de la app
- **Minimizar la app ya no corta la descarga de una actualización** («Software caused connection abort»): mientras descarga, una notificación con el progreso mantiene la app activa, y si la conexión se cae sigue desde donde iba (hasta 3 intentos) en vez de mostrar el error.
- Si termina con la app en segundo plano, aparece «Actualización descargada»: al tocarla o al volver a la app se abre el instalador.

### 🎵 Reproductor de música (petición de usuarios, como el de MT)
- **Sigue sonando en segundo plano:** al cerrar la ventana con Atrás o tocando fuera, la música continúa, con notificación y controles en la pantalla de bloqueo. La ✕ la detiene. Tocar la notificación vuelve a abrir la ventana con la canción que suena.
- **La carpeta es la lista:** las canciones de la misma carpeta, en orden natural (2 antes que 10); anterior/siguiente (mantener pulsado: ±10 s).
- **Repetir** (no, la carpeta o esta canción), **aleatorio** y **velocidad** (0.5x a 2x).
- **Título, artista y carátula** desde las etiquetas del archivo; si no tiene, se muestra el nombre.
- Pausa sola al desconectar los auriculares y respeta llamadas u otras apps de audio.

# OpenManager v2.0.44: Vibración Opcional y Editor sin Cierres por Memoria

### 🛠 Estabilidad
- **Editor de texto:** abrir parcialmente un archivo binario grande (p. ej. 50 MB) cerraba la app en teléfonos con poca memoria. Ahora el límite se ajusta a la memoria del teléfono (20 MB en la mayoría, menos en los de 128 MB), el texto se carga sin copias intermedias (bastante menos memoria con saltos de línea de Windows) y, si aun así no cabe, el editor lo dice y ofrece el editor HEX en vez de cerrarse.

### 📳 Vibración (idea de usuarios de MP Manager)
- **Nuevo grupo «📳 Vibración» en Ajustes**, con dos opciones:
  - **Vibrar al tocar** (activada): un toque al seleccionar cada archivo (también al arrastrar sobre varias filas), al seleccionar todo o invertir la selección, al copiar una ruta o nombre y en las pulsaciones largas. Si la desactivas, OM deja de vibrar también en las pulsaciones largas de la lista.
  - **Vibrar al terminar una tarea** (desactivada): una vibración al terminar una copia, movimiento, extracción o borrado; dos si falló. No vibra si cancelas.

# OpenManager v2.0.43: Estabilidad, Carpetas Fijadas e Instalar como Google Play

### 🛠 Estabilidad
- **Editor de texto:** al abrir un archivo grande sin colores (o texto plano), el editor fallaba internamente en cada línea que dibujaba, miles de veces al desplazarse: ahora dibuja sin esos errores y sin gastar memoria extra por línea.

### 📌 Carpetas fijadas arriba
- Mantén pulsada una carpeta → **Fijar arriba**: queda siempre al principio de su carpeta (las fijadas, por nombre), con un 📌. **Desfijar** la devuelve a su sitio. Idea de los usuarios de MP Manager.

### 📲 Instalar como Google Play
- Nuevo ajuste **Instalar como Google Play**: con root o Shizuku, las apps instaladas desde OM figuran como instaladas desde Google Play (`pm install -i com.android.vending`), así dejan de pedir que las reinstales desde Play.

# OpenManager v2.0.42: Extraer Particiones de OTAs y el Video Recuerda su Rotación

### 📦 payload.bin: extraer particiones
- Al tocar un **payload.bin** (suelto o dentro del zip de la OTA), el botón **Extraer…** deja elegir las particiones (boot, system, vendor…) y las guarda como **.img** en una carpeta junto al archivo (`<nombre>_img`), con progreso y Cancelar, como el «payload dumper» de MT. Lee el payload de una sola pasada, así funciona incluso dentro del zip, y desempaqueta bloques sin comprimir, xz, bz2 y zstd.
- Las OTAs **incrementales** no se pueden extraer (solo parchean las particiones anteriores); OM lo explica en lugar de fallar.

### 🎬 Reproductor de video
- La rotación que elijas con el botón (**horizontal** o **vertical**) se **recuerda** para los siguientes videos. En **automático** (lo de siempre) cada video se abre según su forma.

# OpenManager v2.0.41: El Editor ya no se Cuelga con HTML/CSS

### 🛠 Editor de texto
- Abrir un **HTML** (o CSS, o código) con números que empiezan por punto, como `.5em` u `opacity:.85`, **cerraba la app** al rato por falta de memoria: el resaltado de sintaxis se quedaba atascado en ese punto. Arreglado, y además el resaltado ya nunca puede quedarse dando vueltas en el mismo sitio.

### 🎨 Tema claro
- En **Aplicaciones**, con el tema claro, el botón **Actualizar** era blanco sobre blanco: ahora toma el color del tema como los demás.
- En el **detalle de una app**, con el tema claro, los títulos de cada opción (Abrir, Ajustes, carpetas, Extraer APK…) eran invisibles: ahora usan el color de texto del tema.

# OpenManager v2.0.40: Gestos de Gboard en el Editor y Ordenar como MT

### 🔍 Búsqueda en un solo diálogo, con historial
- **Buscar archivos** abre directamente un diálogo como el de MT: nombre con comodines `*` y `?`, **historial** desplegable (mantén pulsada una búsqueda para **fijarla** arriba), **Buscar en subcarpetas**, **Distinguir mayúsculas** y **Expresión regular**.
- **Búsqueda avanzada**: filtrar por **tamaño** (mín./máx., p. ej. 500K o 2M) y por **texto que contiene el archivo**.
- Las casillas se recuerdan para la próxima vez. Buscar y reemplazar texto y los duplicados siguen en el menú ⋮.

### ☑️ Seleccionar todo en un toque
- La barra de abajo, al seleccionar archivos, tiene ahora un botón **Seleccionar todo** (antes estaba en ⋮ o manteniendo pulsada la ✕). Si ya está todo seleccionado, el mismo botón quita la selección.

### 🖼 Imágenes dentro de comprimidos
- Una imagen dentro de un zip/rar (al tocarla, o con «Abrir con → Visor de imágenes») se abre con el **visor de OM**, no con la galería del sistema.
- La carpeta **open_cache** ya no crece sin fin: las copias de más de un día se borran solas y nunca pasa de 256 MB.

### 📂 OpenManager en el selector de archivos de Android
- Al elegir un archivo desde otra app (por ejemplo, para subirlo a ChatGPT) entrando en **OpenManager**, ahora aparecen también los archivos y carpetas que empiezan por punto cuando el selector tiene activado «Mostrar archivos ocultos». Antes OM los quitaba siempre.

### ↕️ Ordenar en un solo diálogo
- **Ordenar y vista** muestra todo a la vez, como MT: criterio (nombre, tamaño, fecha, tipo) y las casillas «Solo esta carpeta», «Orden inverso» y «Carpetas primero». Se aplica todo con **Aceptar**; antes se cerraba tras cada toque y había que volver a abrirlo para cambiar otra cosa. El título dice si es el panel izquierdo o el derecho, y la vista (lista, cuadrícula, galería) está en el botón **Vista…**.

### ⌨️ Editor de texto
- Los gestos de **Gboard** vuelven a funcionar: deslizar en la **barra espaciadora** mueve el cursor y deslizar en **borrar** quita palabras. El editor seguía sin sugerencias ni autocorrección, pero las desactivaba de una forma que también le ocultaba al teclado el texto alrededor del cursor.

# OpenManager v2.0.39: Herramientas en Filas, Backup de Apps con Shizuku y Carpeta OM2

### 🧭 Barra lateral
- Las **herramientas** vuelven a ser **filas** con su nombre al lado (la cuadrícula de círculos de la v2.0.38 no convencía). La lista es más corta que antes: Ajustes sigue siendo el engranaje de arriba, y **Acerca de** y **Salir** siguen **fijos abajo**, siempre visibles.
- «Herramientas APK / Apktool» ahora se llama solo **Apktool**.

### 💾 Backup de apps: siempre visible
- En el detalle de una app, **Backup de la app y sus datos** aparece siempre (antes se llamaba «Copiar app y datos» y solo salía con root). Funciona como **Android-DataBackup**: los APK tal cual y cada carpeta de datos en un `.tar.gz`; al restaurar, los archivos vuelven al usuario de la app con su etiqueta SELinux.
- Al tocarlo **pide root**; si no hay root, usa **Shizuku** (pidiendo su permiso si hace falta). Con Shizuku se guardan los **APK** y los **datos compartidos** (Android/data, obb, media); los datos privados de la app solo se pueden leer con root, y así lo avisa al terminar.
- **Restaurar** pide root al tocarlo; la lista de backups se puede ver y borrar sin root.

### 📦 Archivos comprimidos
- Dentro de un **.gz** (un solo archivo comprimido), el archivo ya no sale con **0 B**: muestra su tamaño real, leído del final del .gz sin descomprimirlo.
- Al **extraer, copiar o mover**, la carpeta ya no parpadea recargándose cada segundo mientras aparecen los archivos: se actualiza **una vez, al terminar**.

### 📄 Lista de archivos más ajustada
- El nombre y la fecha quedan **más pegados al icono** (como MT), así cabe la fecha completa en paneles estrechos.
- Dentro de un archivo comprimido ya **no se muestran los permisos** (rwx…): ahí no sirven para nada.

### 📁 La carpeta de la app ahora es OM2
- Lo que la app guarda en el almacenamiento (backups, registros de errores, actualizaciones, proyectos de Apktool, APK extraídos y la papelera) va ahora a **`OM2/`** en lugar de `OpenManager/`. Al abrir la app, la carpeta vieja se **renombra sola** con todo dentro (si ya existe `OM2`, no se mezclan).

# OpenManager v2.0.38: Barra Lateral sin Desplazar y Selección más Precisa

### 🧭 Barra lateral más compacta
- Las **herramientas** (APK, Aplicaciones, Apps en ejecución, Editor, Terminal, Conexiones y Papelera) son ahora una **cuadrícula de iconos**, 4 por fila, en lugar de una fila cada una: la barra cabe en pantalla sin bajar.
- **Acerca de** y **Salir** quedan **fijos abajo**, siempre visibles.
- **Ajustes** ya no aparece repetido: es el engranaje de arriba.

### 👆 Seleccionar solo deslizando
- **Mantener presionado** un archivo (en el nombre o en el icono) abre su menú, pero **ya no lo selecciona**: al cerrar el menú no queda nada marcado. Para seleccionar se **desliza hacia la derecha**.
- En la **vista galería** (miniaturas de video y fotos sin nombre), desplazar la lista con un gesto algo inclinado ya no selecciona sin querer. Tampoco selecciona tocar la lista mientras se sigue moviendo. Un deslizamiento claro hacia la derecha sigue seleccionando.

### ⚡ Menos hilos dormidos
- Los hilos que cargan carpetas (locales y remotas) y los nombres de las apps ahora **se cierran solos tras 20 s sin trabajo**. Antes se quedaban vivos para siempre: tras abrir una carpeta remota grande (SFTP/SMB) quedaban **24 hilos parados** ocupando memoria. La velocidad de carga es la misma.
- La pantalla principal ya no crea los botones flotantes ocultos de «Nuevo archivo / Nueva carpeta» (nunca se ven en doble panel): eran 4 botones con sus sombras y ~80 animaciones en memoria.

### 🚀 Arranque más ligero
- Abrir la app ya no prepara el formato de fechas de FTP (se carga la primera vez que usas FTP): eran unos 40 ms en cada arranque. De los 6 formatos de fecha de la lista solo se prepara el que elegiste.

### 📊 Diálogo de progreso más fiable
- Una copia o extracción que pasa de medio segundo muestra su diálogo aunque todavía no haya mandado un nuevo avance (un archivo grande avisa pocas veces).

### 📦 Resaltado más suave al volver
- Al salir de un zip (o al localizar un archivo), la fila de la que vienes se marca con un tono **mucho más suave** que una selección, con su rayita lateral. Ya no parece que esté seleccionada.

# OpenManager v2.0.37: Progreso en Pantalla, payload.bin en OTAs y Rotación del Video

### 📊 Copiar, mover y extraer: progreso en pantalla
- Una copia, extracción o compresión que tarda más de medio segundo muestra un **diálogo con su progreso**, **Ocultar** y **Cancelar** (como MT). Al terminar avisa «Terminado» o «Falló». Antes solo se veía en la barra de notificaciones, y con un archivo grande no se sabía si había terminado.

### 📦 payload.bin dentro del zip de una OTA
- Un `payload.bin` **dentro del zip de la OTA** decía «No es un payload de OTA de Android»: en una OTA real va sin comprimir y, por sus GB, en formato ZIP64, que la lectura por flujo no manejaba. Ahora se lee directamente del zip (solo su índice).

### 🧭 Navegación más fluida y editor HEX con barra de desplazamiento
- La barra de carga bajo la ruta solo aparece si una carpeta tarda en cargar (más de 0,2 s): en las carpetas rápidas ya no parpadea en cada toque.
- El **editor HEX** tiene una **barra de desplazamiento rápido** para recorrer archivos enormes arrastrando el indicador.

### 🔄 Reproductor: botón de rotación
- Nuevo botón en la barra superior del reproductor: **automática** (según la forma del video) → **horizontal** → **vertical**.

# OpenManager v2.0.36: Copias de Seguridad de Apps

### 💾 Copia de seguridad y restauración de apps (root)
- En el detalle de una app (Aplicaciones), **Copiar app y datos** guarda en `OpenManager/Backups/<app>/<fecha>/`: los **APK** (también los split), los **datos internos** sin sus cachés, los datos protegidos del dispositivo, **Android/data**, **Android/obb** y **Android/media**, cada uno en un `.tar.gz` (el mismo método que Android-DataBackup). La app se detiene mientras se copia, para que la copia quede consistente.
- **Restaurar** reinstala la app si falta (con todos sus split) y devuelve sus datos: los archivos pasan al usuario de la app (aunque haya cambiado al reinstalar) y recuperan su etiqueta SELinux, sin lo cual la app no podría leerlos. Desde la misma lista se puede borrar una copia.
- Necesita root: Shizuku no puede leer los datos privados de otras apps.

# OpenManager v2.0.35: Aplicaciones más Rápida

### ⚡ Aplicaciones: abre más rápido
- Los **iconos** de las apps se guardan en una copia pequeña en disco (se renueva cuando la app se actualiza). Antes, cada vez que Android liberaba memoria se perdían y se volvían a pedir al sistema uno por uno, algo lento en algunos teléfonos (Huawei/Honor aplican el tema a cada icono).
- La lista guardada se lee **fuera del hilo principal**: la pantalla ya no se queda esperando al abrir.
- **Detener**, **Borrar datos** y **Desactivar** ahora aparecen también con **Shizuku** (en la v2.0.34 solo se veían con root) y ya no dicen «(Root)».

# OpenManager v2.0.34: Pulsación Larga Personalizable, Apps con Shizuku y Atrás que Quita la Selección

### 👆 Pulsación larga personalizable en la barra inferior
- Cada botón de abajo (atrás, adelante, nuevo, ⇄, inicio) puede tener su **acción al mantenerlo pulsado**: filtro rápido, buscar por nombre, resultados de búsqueda, marcadores, nuevo archivo, actualizar, terminal, mostrar ocultos u ordenar.
- Si un botón no tiene acción, al mantenerlo pulsado pregunta cuál quieres. Para cambiarlas: **Ajustes → Pulsación larga de la barra inferior**. Inicio sigue abriendo los marcadores por defecto.

### 📱 Aplicaciones: también con Shizuku
- **Forzar detención**, **Borrar datos** y **Desactivar/Activar** una app ya no necesitan root: si no hay root, se hacen con **Shizuku**. Sin ninguno de los dos, lo dice claramente en vez de un error genérico.

### ↩️ Atrás con archivos seleccionados
- Con archivos seleccionados, **Atrás quita la selección** en lugar de subir de carpeta.

# OpenManager v2.0.33: OpenManager en el Selector de Archivos y ADB/fastboot por OTG

### 📂 OpenManager en el selector de archivos del sistema
- Ahora OpenManager aparece en **«Abrir desde…» / «Guardar en…»** de cualquier app (el selector de archivos de Android), con el almacenamiento interno y las tarjetas SD. Desde ahí otras apps pueden abrir, guardar, renombrar y borrar archivos. Tiene búsqueda y miniaturas de imágenes.
- Solo muestra el almacenamiento compartido: las carpetas privadas de `/data` quedan fuera. Requiere que OpenManager tenga acceso al almacenamiento.

### 📂 «Abrir con…» como en MT
- **«Abrir con…»** del menú de un archivo ahora muestra primero los **visores internos** (texto, comprimidos, imágenes, HEX, PDF, HTML…) para abrir cualquier archivo, tenga la extensión que tenga, con el que quieras. Al final, **«Otras apps…»** abre el selector del sistema.
- **Visor de comprimidos:** abre el archivo dentro de OpenManager (zip, 7z, rar, tar, apk… aunque se llame `.bin`); antes lo mandaba a otra app.
- **HTML** desde ese menú usa el visor de HTML nuevo.

### 📤 Compartir con el panel del teléfono
- **Compartir** ahora abre el panel para compartir **propio del teléfono**, con **Huawei Share**, Quick Share de Samsung, etc., como las demás apps. Antes se usaba el selector genérico de Android, que en Huawei no mostraba Huawei Share («无法使用直接分享功能»). Aplica al explorador, al visor de imágenes, al PDF y al DOCX.

### 🔌 USB: ADB y fastboot por OTG (en Conexiones)
- Conecta **otro teléfono** con un cable OTG y manéjalo desde OpenManager, sin PC:
  - **ADB** (Android encendido con depuración USB): información del dispositivo, ejecutar comandos de shell, **instalar un APK** y reiniciar (sistema, bootloader, recovery, fastbootd). La primera vez el otro teléfono pregunta «¿Permitir depuración USB?».
  - **Fastboot** (bootloader): ver sus variables, **flashear una imagen** en una partición (con confirmación) y reiniciar.
- Hecho con la API USB que ya trae Android y los protocolos ADB/fastboot escritos a mano: **sin librerías**, unos pocos KB.

# OpenManager v2.0.32: Visor de HTML, Contenido de payload.bin, AV1 4K60 Corregido y Gestos con Iconos

### 🎞️ AV1 4K60: se corrige el retroceso de la v2.0.31
- La v2.0.31, al atrasarse, dejaba de decodificar **todos** los cuadros prescindibles durante 8 s. En videos donde 7 de cada 10 cuadros lo son, eso bajaba un 4K60 AV1 en un Galaxy A07 de ~26 a ~16 fps aunque el procesador podía con más.
- Ahora se salta solo **la parte necesaria**: uno en seguida si el último cuadro llegó tarde, y además una proporción que sube un poco con cada cuadro tarde y baja despacio mientras todo llega a tiempo. El decodificador se acomoda a lo que da el procesador y casi no tira cuadros ya decodificados. En la simulación con los números del A07 muestra más cuadros que la v2.0.30 y la v2.0.31 en todos los casos (por ejemplo 32,6 fps frente a 29,4 y 19,1); una prueba automática lo vigila.
- El panel de estadísticas muestra qué parte se está saltando («skip 45%»).

### 🌐 Visor de HTML
- Los archivos `.html`, `.htm`, `.xhtml` y `.shtml` se abren **renderizados**, con el WebView del sistema: **no agrega peso** a la app. Una página guardada en el teléfono carga su CSS, scripts e imágenes de la misma carpeta; las páginas en SFTP/SMB o dentro de archivos comprimidos también se ven.
- Seguro: la página no puede leer otros archivos del teléfono, y los enlaces a la web, correo o teléfono se abren en su app.
- Menú ⋮: **Recargar**, **Editar código fuente** (editor de texto) y **Abrir en el navegador**. Atrás vuelve a la página anterior si seguiste un enlace. Zoom con dos dedos.

### 📦 payload.bin: ver su contenido sin extraer
- Al tocar un **`payload.bin`** de una OTA de Android se ven sus **particiones** (boot, system, vendor…), el tamaño de cada una, cómo está comprimida (xz, zstd, bz2…) y cuántas operaciones tiene, además de si la OTA es completa o incremental. Solo se lee el índice del principio del archivo (unos KB), nunca los gigabytes de datos: es instantáneo, también dentro del zip de la OTA. Botón para copiar la lista.

### 🖼️ PNG transparentes
- Las imágenes **PNG y WebP con transparencia** se muestran sobre un **fondo de cuadritos** (como en los editores de imagen) en lugar de negro, así se ve qué parte es transparente. Solo detrás de la imagen, no en los bordes, y también en imágenes enormes.

### 🌙 Cambio rápido de tema
- Nuevo botón de **luna/sol** junto al engranaje en la cabecera del menú lateral (como el modo noche de MT Manager): un toque cambia entre tema **claro** y **oscuro** al instante, sin entrar a Ajustes. Si usas negro AMOLED, se mantiene en el modo oscuro.

### 🔎 La búsqueda no se repite
- Al abrir un archivo de los resultados y volver, la búsqueda **empezaba de nuevo**: cada vez que se volvía a la pantalla principal se recargaban los dos paneles. Ahora solo se recargan cuando se acaba de dar el permiso de almacenamiento, y una búsqueda hecha se queda como está.
- **«Resultados de búsqueda»** muestra la última búsqueda **al instante desde la memoria**, sin recorrer las carpetas otra vez (era lento y gastaba batería).
- La barra superior muestra **cuántos resultados** hay («12 resultados…» mientras busca).
- Cada resultado muestra **en qué carpeta está** (`./Pictures/WeiXin/`) en lugar de la fecha.
- Como en MT: **tocar un resultado abre su carpeta** con el archivo resaltado; volver a la lista es un toque en «Resultados de búsqueda». Los videos mantienen su diálogo (ver o ir a la ubicación).

### 🧾 Subtítulos que no se cortan
- El subtítulo del **visor DOCX** (palabras y tiempo de lectura) quedaba cortado bajo la barra; igual en el editor **ARSC**, el visor **SQLite** y el **informe de cierres**. Ahora la barra crece lo necesario.

### 👆 Gestos del reproductor
- **Iconos** en los indicadores: brillo, volumen (alto, bajo, silencio), adelantar/atrasar y 2×.
- **Volumen sin toques accidentales:** el gesto de volumen necesita un deslizamiento más largo y recto para empezar, recorre el rango en toda la altura de la pantalla (antes en el 70 %), y desde **silencio** el primer 15 % del recorrido no hace nada: un video en silencio no se pone a sonar por rozar la pantalla.

# OpenManager v2.0.31: Filtro Rápido, Nombres en Varias Líneas, AV1 4K60 más Fluido y Visor sin Cierres

### 🎞️ Reproductor: 4K60 AV1 a ritmo parejo
- Con la v2.0.30 un 4K60 AV1 en un Galaxy A07 pasó de 6,9 a ~26 fps, pero el procesador decodificaba 35 cuadros por segundo y unos 9 se tiraban por llegar tarde: el decodificador solo se saltaba los cuadros prescindibles mientras iba atrasado, se ponía al día, dejaba de saltar y volvía a atrasarse.
- Ahora, cuando se atrasa (4 cuadros tarde seguidos), sigue saltándose los cuadros de los que no depende ningún otro durante 8 segundos: el video va a un ritmo parejo (≈30 de 60 fps) y todo lo que se decodifica se muestra a tiempo. Un teléfono que sí da abasto no cambia: un cuadro tarde suelto (al adelantar, un tirón) no lo activa.

### 📁 Lista de archivos: nombres y tamaño
- El ajuste **«Líneas máx. de nombre de archivo»** no hacía nada: el nombre siempre salía en una línea (aunque el valor por defecto es 2). Ahora un nombre largo ocupa 2 líneas y la fila crece lo necesario. Nueva opción: **3 líneas**.
- El **tamaño** ya no se corta en paneles estrechos (`494.8…`): va a la derecha de la fecha y siempre se ve entero; si falta espacio se recorta la fecha.
- El **desplazamiento** (marquesina) funciona con 1 línea; con 2 o 3 líneas el nombre se muestra completo en vez de desplazarse. En el modo de rendimiento la marquesina sigue desactivada para ahorrar batería.

### 🔎 Filtro rápido y «Resultados de búsqueda»
- **Filtro** (menú ⋮) ya no abre una ventana: la barra superior se convierte en un campo de texto y el panel se filtra **mientras escribes**, solo en la carpeta actual (como en MT Manager). La X o Atrás lo cierran; al entrar a otra carpeta se cierra solo. La búsqueda en subcarpetas sigue en **Buscar archivos**.
- Nueva entrada **«Resultados de búsqueda»** en el menú ⋮: después de abrir un archivo o irte a otra carpeta, vuelve a mostrar la última búsqueda de ese panel.

### 🖼️ Visor de imágenes
- **Cierre al pasar a segundo plano:** al abrir una imagen de una carpeta o búsqueda con muchas imágenes (por ejemplo 1.000) y salir de la app o hacer una captura de pantalla, OpenManager se cerraba (`TransactionTooLargeException`): la lista de imágenes se guardaba dos veces en el estado de la pantalla (~2 MB). Ahora el estado solo guarda las imágenes borradas (unos bytes).
- **Tema claro:** el menú ⋮ del visor (Eliminar, Compartir) tenía texto blanco sobre fondo claro. Ahora es oscuro, como el visor.

# OpenManager v2.0.30: Editor HEX sin Límite de Tamaño y AV1 4K más Rápido

### 🔢 Editor HEX: archivos de cualquier tamaño
- Se acabó el límite de **25 MB**. El editor ya no carga el archivo entero en memoria: lee del disco solo las páginas que se ven (unos pocos MB de RAM), así que un `global-metadata.dat`, un `.so` o un `.obb` de cientos de MB o varios GB **abre al instante**.
- Las ediciones (sobrescribir, insertar, borrar, rellenar, reemplazar todo) se guardan como una lista de cambios sobre el archivo original: cuestan lo mismo en un archivo de 2 GB que en uno de 2 KB, y **deshacer/rehacer** también.
- **Guardar es rápido:** si el tamaño no cambió, solo se escriben los bytes editados dentro del archivo; si insertaste o borraste bytes, se reescribe a través de una copia temporal.
- La **búsqueda** (hex o texto) y **reemplazar todo** recorren el archivo en segundo plano sin congelar la pantalla. «Reemplazar todo» se deshace de una sola vez.
- Los hashes (MD5/SHA-1/SHA-256) de **Información del archivo** se calculan leyendo por bloques.
- Girar la pantalla ya no pierde las ediciones sin guardar.

### 🎛️ Editor HEX: interfaz más limpia
- Se quitaron los botones **EDITAR / HEX / TXT** de abajo. La barra inferior ahora es una sola franja plana con el color de la barra del explorador: **offset** (tócalo para ir a otro) y el valor del byte en HEX, UINT8, INT8, INT16, INT32, ASCII, binario y FLOAT32 (toca uno para copiarlo).
- **Para editar un byte:** tócalo otra vez cuando ya está seleccionado, o mantenlo pulsado.
- El **subtítulo** (tamaño y offset) ya no queda cortado bajo la barra de estado.
- En vertical se muestran **8 bytes por fila**, así la columna ASCII cabe sin desplazar de lado; en horizontal, 16. La letra crece para llenar el ancho y los títulos de las columnas quedan alineados con los bytes.

### 🎞️ Reproductor: AV1 4K60 sin decodificador por hardware
- Por encima de 1080p60 (4K, 1440p60), nuestro dav1d pasa a **modo rápido**: no sintetiza el *film grain* ni aplica los filtros CDEF y de restauración, que se llevan buena parte del tiempo de decodificado. En una pantalla de teléfono (720p o 1080p) un 4K se ve igual sin ellos. Entre 1080p30 y 1080p60 solo se omite el grano. Los teléfonos con AV1 por hardware no cambian.
- **Estadísticas más claras:** el panel muestra el modo de dav1d y los núcleos, los cuadros **decodificados por segundo** (no solo los mostrados), los que no hizo falta decodificar y, cuando el procesador es el límite, lo dice: «CPU limit: decodes 14 of 60 fps».

### ⌨️ Terminal: barra superior y barra de escritura
- La **barra superior** y la franja de sesión toman el color de la barra del explorador (gris, negro en AMOLED, claro en el tema claro) en vez del azul marino con cápsulas con borde, punto con halo e iconos de colores. Ahora la sesión es un texto con un punto de estado, la carpeta y el tamaño de letra son texto plano, y todos los iconos van en un solo color.
- La **barra de escritura** y los **atajos** de SSH (probe, tmux…) quedan planos sobre el color de la barra de teclas, con separadores, como la barra de símbolos del editor. Se acabaron las cajas redondeadas.
- La terminal llena su área sin el marco de color alrededor.

### 📝 Editor de texto: archivos grandes
- Abrir un archivo de más de 20 MB mostraba una **pantalla vacía**: el mensaje existía, pero quedaba oculto detrás del fondo del editor. Ahora se ve, con dos botones: **Abrir en el editor HEX** (sin límite y con búsqueda de texto) y **Ver los primeros 20 MB (solo lectura)**. En ese modo no se puede guardar, para no recortar el archivo.

### ☰ Menú lateral
- El logo de arriba ya no queda pegado al borde de la pantalla: se alinea con la columna de iconos y el título con los textos.
- «Acerca de OpenManager» pasa a llamarse **«Acerca de»**.

# OpenManager v2.0.29: Gestos en el Reproductor, Barra de la Terminal Renovada y APK más Ligero

### 🎬 Reproductor de video: gestos
- **Deslizar en horizontal:** adelanta o atrasa con vista previa en vivo (`+0:15  1:23 / 45:00`). Un deslizamiento de lado a lado recorre 2 minutos (o el video entero si es más corto).
- **Deslizar en vertical:** a la izquierda el **brillo**, a la derecha el **volumen**, con su porcentaje en pantalla.
- **Mantener pulsado:** reproduce a **2×** mientras el dedo siga abajo; al soltar vuelve a la velocidad elegida.
- **Pellizcar:** cambia entre **ajustar a la pantalla** y **llenar la pantalla**.
- Siguen el toque (controles) y el doble toque (−10 s / pausa / +10 s).

### 🎞️ AV1 en 4K sin decodificador por hardware
- Los teléfonos sin decodificador AV1 por hardware (como el Galaxy A07) decodificaban AV1 con el decodificador de Android, que **usa solo la mitad de los núcleos**: un video AV1 en 4K iba a unos 6 fps. Ahora OpenManager trae su propio **dav1d 1.5.5** (el decodificador AV1 más rápido que existe) usando **todos los núcleos** y varios cuadros en paralelo.
- Cuando el teléfono va atrasado, los cuadros AV1 de los que no depende ningún otro **ya no se decodifican** (antes se decodificaban para luego tirarlos por llegar tarde): el trabajo se va a los cuadros que sí se ven.
- Si el teléfono sí tiene decodificador AV1 por hardware, se sigue usando ese (es más rápido y gasta menos batería).
- Solo para 64 bits (ARM64); añade ~0,9 MB, compensados de sobra por el recorte de x86.

### ⌨️ Terminal: barra de teclas renovada
- Ahora se ve como la barra del explorador y la del editor: mismo color (gris, negro en AMOLED, claro en el tema claro), teclas planas, iconos para flechas, Tab, borrar y teclado, y separadores entre grupos. Se acabaron las teclas con sombra y los colores sueltos. Ctrl/Alt se resaltan con el color de acento cuando están activos.

### 📦 APK más ligero (−2,5 MB)
- El APK publicado ya solo trae código nativo para **ARM** (todos los celulares). Se quitaron x86 y x86_64 (emuladores de PC y celulares Intel de 2014).

### 📝 Editor: sin franjas vacías
- Arriba, entre la barra de estado y la barra del editor, quedaba una franja vacía (y oscura en algunos temas): el margen de la barra de estado se sumaba dos veces. Abajo pasaba lo mismo con la barra de navegación bajo la barra de símbolos. Ahora cada margen se aplica una sola vez, en cualquier teléfono.

### 🧾 Registro de cierres
- Cuando Android cierra OpenManager **en segundo plano** para liberar memoria (algo normal, por ejemplo, mientras reproduces un video pesado en otra app), ya no se guarda como «cerrada inesperadamente». Solo se registra si pasa con la app en pantalla.

# OpenManager v2.0.28: Barra de Desplazamiento sin Toques Accidentales, Filtro que Termina y Botón Salir

### 📜 Barra de desplazamiento rápido
- Ahora **solo se arrastra desde su bloque visible**. Antes, deslizar en cualquier punto de la franja del borde del panel hacía saltar la lista, y en el panel izquierdo esa franja queda justo en el centro de la pantalla, donde pasa el pulgar al usar el teléfono con una mano. Un deslizamiento fuera del bloque desplaza la lista con normalidad.

### 🔎 Filtro
- En una carpeta vacía (o cuando ya terminó), la **barra azul ya no se queda girando** sin fin.
- **Atrás quita el filtro** (y cancela la búsqueda si aún corre) sin salir de la carpeta; ya no hace falta cerrar la app.

### ☰ Menús
- **Salir** al final del menú lateral: cierra OpenManager y lo quita de las apps recientes.
- El menú **⋮** es más compacto: filas más bajas y texto más pequeño.

### 📄 Lector PDF
- Al girar a **horizontal**, las páginas ya no se estiran: mantienen su proporción y se queda en la página que estabas leyendo.

### 📝 Editor
- El botón de **Solo lectura / Edición** de la barra superior era blanco y en el tema claro no se veía. Ahora toma el color de la barra y muestra el modo actual: **candado abierto** = puedes editar, **candado cerrado** = solo lectura (mantenlo pulsado para ver su nombre).
- Los colores de sintaxis ya no se desplazan de línea en archivos con saltos de línea `\r` sueltos (formato antiguo de Mac o archivos binarios).

# OpenManager v2.0.27: Atrás que se Detiene en el Almacenamiento, VPS que se Desconecta y Ordenar con Marca

### ⬅️ Atrás
- **Sin root**, Atrás se detiene en el almacenamiento interno (o en la raíz de la tarjeta SD/USB) en lugar de subir a `/storage/emulated`, `/storage` y `/`, carpetas que una app sin root no puede leer (pantallas vacías). Allí, Atrás de nuevo ofrece salir de la app.
- **Con root**, Atrás sigue subiendo hasta `/`.
- En ambos casos `/` sigue a un toque desde el menú lateral (Raíz).

### 🖥️ Archivos del VPS: salida limpia
- **Atrás** en la raíz del VPS sale al almacenamiento del teléfono.
- **Inicio** lleva primero a la carpeta de inicio del VPS; si ya estás en ella, sale al almacenamiento del teléfono.
- Al salir (o al cerrar el explorador), la conexión de archivos con ese servidor **se cierra** y se borran sus listados en caché, así no queda nada consumiendo red ni memoria. La sesión SSH de la terminal sigue abierta.

### 🔌 SSH caído en segundo plano
- Si la conexión SSH/Telnet se cae mientras la app está en segundo plano, al volver ya no se queda la pantalla congelada con «[Connection closed - press Enter]»: aparece **«Conexión perdida»** con **Reconectar** o **Lista de servidores**. La sesión muerta se descarta y libera su memoria.

### 📝 Editor de código
- **Barra de símbolos rediseñada:** ahora se ve como la barra inferior del explorador: mismo color (gris, negro en AMOLED, claro en el tema claro), teclas planas con efecto al pulsar, iconos vectoriales del mismo tamaño (flechas, tabulación, sangría, nueva línea, deshacer/rehacer, buscar, pegar, seleccionar todo) y separadores entre grupos. Mantén pulsada una tecla para ver su nombre. Se acabaron las cajitas oscuras con glifos sueltos, que en el tema claro eran invisibles.
- **Menú ⋮ con iconos:** Guardar como, Posición anterior/siguiente, Sintaxis, Ir a línea, Ajuste de línea, Números de línea, Solo lectura, Tema, Estadísticas, Fin de línea, Codificación, Preferencias y Recargar.
- **C y C++ por separado:** cada uno con sus palabras clave (C++ añade clases, plantillas, `nullptr`, conversiones…). `.c`/`.h` abren como C; `.cpp`, `.hpp`, `.cc`, `.ino`… como C++.
- **Cambiar la sintaxis recolorea el texto** al momento (comprobado: de Texto plano a Java en el emulador).

### ⚙️ Ajustes
- Los últimos ajustes (Idioma…) quedaban medio tapados por la barra de navegación del sistema y costaba tocarlos: la lista ahora deja ese espacio y se pueden subir por encima.

### ✔️ Ordenar y vista
- El criterio activo (Nombre, Tipo, Tamaño o Fecha) lleva una **marca ✓** y va en negrita; también se marcan «Invertir orden» y «Carpetas primero» cuando están activos.

# OpenManager v2.0.26: Nuevo Editor de Código

### 🚀 Motor nuevo, rápido con archivos enormes
- El editor de texto se ha reescrito sobre un motor de código (sora-editor) que **solo dibuja las líneas que se ven**. Abrir, desplazarse y escribir en archivos de cientos de miles de líneas ya no congela la pantalla.
- El coloreado de sintaxis se calcula **en segundo plano**, nunca en el hilo de la interfaz, y se actualiza mientras escribes.
- **Deshacer/Rehacer** con historial completo, que se conserva al girar la pantalla (antes se podían perder las ediciones al rotar).

### ✍️ Más cómodo
- Selección con asas y lupa, menú flotante de copiar/cortar/pegar, y doble toque para seleccionar palabras.
- **Zoom con dos dedos** suave; el tamaño se recuerda.
- Resaltado de la pareja de **llaves y paréntesis** y líneas guía de bloques.
- Sangría automática al pulsar Intro (un nivel más tras `{`, `(`, `[` o `:`) y cierre automático de llaves y comillas.
- El teclado no autocorrige ni sugiere palabras dentro del código.
- Buscar y reemplazar (texto, palabra completa o expresión regular) en segundo plano, con el contador de coincidencias.
- Barra de símbolos: los botones de sangría actúan sobre todas las líneas seleccionadas; las llaves y comillas envuelven la selección.

### 🧹 Menú ⋮ más corto
- Quitados **Actualizar** (desliza hacia abajo en la lista para recargar), **Añadir marcador** (se hace desde **Marcadores** → «Añadir esta carpeta a marcadores») y **Salir** (el botón atrás cierra la app).

### 🎨 Tema claro
- En el menú ⋮, los iconos de Seleccionar todo, Archivos ocultos, Intercambiar paneles, Marcadores, Añadir marcador, Establecer como inicio y Salir eran blancos y desaparecían sobre el menú blanco. Ahora usan el color de los controles del tema (se ven en claro, oscuro, AMOLED y Material 3).
- El ajuste de línea funciona: el editor viejo lo ignoraba (un JSON de una sola línea no se partía aunque la opción estuviera marcada).

### 🧩 Se mantiene todo lo anterior
- Temas, codificaciones, CRLF/LF, ir a línea, historial de posiciones, solo lectura, «Guardar como», documentos nuevos desde la barra lateral, aviso de cambios externos y protección DeadMan.
- Las estadísticas del archivo ahora están traducidas.

# OpenManager v2.0.25: Editor de Texto Más Rápido, Estable y Abierto desde la Barra

### 📝 «Editor de texto» desde la barra lateral
- Antes se abría y se cerraba al instante (el editor exigía un archivo). Ahora abre un **documento nuevo «Sin título»**.
- Al guardar aparece **«Guardar como…»**: nombre (ya seleccionado para escribir encima) y carpeta, con la del panel abierto propuesta. Avisa si el archivo ya existe.
- Si sales sin guardar un documento con texto, pregunta antes de descartarlo.
- **«Guardar como…»** también está en el menú para cualquier archivo, para guardar una copia con otro nombre o en otra carpeta.

### ⚡ Rendimiento con archivos grandes
- El número de línea, la columna y los números del margen ya no recuentan todo el archivo en cada tecla ni en cada fotograma del scroll: se actualizan solo con lo que cambia. En archivos de miles de líneas escribir y desplazarse ya no da tirones.
- En textos largos, el coloreado de sintaxis repinta solo la zona visible.
- Intro y Retroceso ya no copian el archivo entero.
- La búsqueda del paréntesis o llave pareja tiene un límite.
- Los archivos remotos (SFTP, SMB…) ya no se consultan al servidor cada 2,5 s para ver si cambiaron; solo al volver al editor.

### 🛡️ Estabilidad
- Pulsar **Guardar** dos veces seguidas podía cerrar la app. Ya no.
- El coloreado de sintaxis leía el texto mientras escribías desde otro hilo; podía fallar o colorear caracteres equivocados. Ahora trabaja sobre una copia y descarta resultados viejos.
- Errores al abrir en lenguaje claro: un archivo demasiado grande dice su tamaño y el límite, y sugiere el editor HEX.

### 🎨 Interfaz
- Con el tema **claro**, la barra de símbolos, la de búsqueda y la de estado tenían texto casi blanco sobre fondo claro (ilegible). Ahora usan los colores del tema.
- La columna se cuenta dentro de la línea real también con ajuste de línea, y «Sel: N» está traducido.

# OpenManager v2.0.24: Vídeos Panorámicos en la Galería y Menú Más Limpio

### 🖼️ Galería
- Los **vídeos** ocupan ahora **dos casillas** a lo ancho: una miniatura panorámica, como el vídeo, en vez de un cuadrado recortado. Tienen la misma altura que las fotos, así las filas quedan parejas.
- Las fotos siguen igual.

### 🧹 Menú ⋮ más limpio
- Se quitó el botón «Vista galería» del menú ⋮ (había demasiados botones).
- **Ordenar** pasa a llamarse **«Ordenar y vista»**. Su primera opción, **«Vista: lista, cuadrícula o galería…»**, permite elegir la vista y aplicarla:
  - a **solo esta carpeta**, o
  - a **todas las carpetas** como predeterminada.

# OpenManager v2.0.23: Sin Cierres al Navegar por Fotos y Vídeos

### 🛠️ Corregido un cierre en Android 14–16 (Samsung y otros)
- La app podía cerrarse sola **al navegar por carpetas de vídeos o fotos** («stableCount < 0» en `MediaScannerConnection`).
- **Causa:** cada vez que la app abría un archivo, **incluso solo para leerlo** (miniaturas, visores), avisaba dos veces al escáner de medios de Android. En una carpeta con muchos vídeos eran decenas de avisos seguidos, y el propio escáner de Android se equivocaba al cerrar su conexión y tumbaba la app desde un hilo del sistema.
- **Ahora:**
  - solo se avisa al escáner cuando un archivo **se escribe** (crear, copiar, mover, borrar), porque leer no cambia nada para la galería;
  - los avisos se agrupan y se envían en un solo lote cada medio segundo, nunca dos a la vez;
  - si aun así Android lanzara ese fallo concreto suyo, se anota en el registro y la app sigue abierta.
- **Más fluido:** al no avisar al escáner por cada lectura, navegar por carpetas grandes de fotos y vídeos gasta menos batería y menos CPU.


# OpenManager v2.0.22: PDF Completo y Contador de Páginas Visible

### 📄 Lector de PDF (aviso de un usuario)
- **Corregido: el PDF solo se veía a medias y no se podía ampliar ni desplazar** (v2.0.19–v2.0.21). Desde la v2.0.19 se amplía el documento entero en lugar de cada página. Para eso se quitó el zoom propio de cada página, y desde entonces la imagen ya no se ajustaba a su marco: la página, que se dibuja más grande que la pantalla para que el texto sea nítido, salía a tamaño real desde la esquina. Ahora cada página llena su marco y el zoom y el desplazamiento vuelven a funcionar. En modo paginado cada página sigue teniendo su propio zoom.
- **Corregido: el contador «Página X de Y» salía cortado por la mitad.** La barra superior medía 44 dp y no cabían el título y el número de página. Ahora mide 56 dp.


# OpenManager v2.0.21: Apps en Ejecución Renovado y «¿Qué Calienta el Móvil?»

### 🌡️ ¿Qué calienta el móvil? (solo root)
- Nueva tarjeta ligera en **Apps en ejecución** con:
  - temperatura de la CPU y de la batería, con un nivel de color (fresco, templado o caliente);
  - las causas principales, como mucho tres: apps que más CPU usan, **brillo de pantalla** (el nivel real del panel), carga y su corriente, y uso de la GPU.
- Lee todo con **un solo comando root** por refresco, sin procesos extra.
- Sin root la tarjeta no aparece.

### 📊 Sin root: RAM real de OpenManager y de tus scripts
- Sin root ni Shizuku, Android solo deja ver los procesos de la propia app. Ahora esa vista es útil:
  - cada proceso (la app y los scripts que ejecuta) muestra su **memoria real (PSS)** en vez de RSS, que contaba entero cada recurso compartido y la inflaba;
  - arriba aparece un resumen: «OpenManager: X de RAM real · app Y · scripts (N) Z»;
  - las pestañas se ocultan, porque solo había unos pocos procesos propios que repartir.
- **Más ligero:** sin root ya no se lanza un proceso `ps` en cada refresco (cada 2,5 s), porque no aportaba nada.

### 🌐 Idiomas
- Los estados de los procesos («RUNNING», «ACTIVE», «ZOMBIE»…) salían siempre en inglés. Ahora salen en tu idioma.


# OpenManager v2.0.20: Miniaturas en Ultra RAM, Vista Galería y APK Grandes al Instante

### ⚡ Ultra RAM
- **Miniaturas en modo ligero.** Antes el modo Ultra RAM las apagaba aunque eligieras verlas. Ahora:
  - al activar Ultra RAM empiezan apagadas (solo iconos);
  - si las activas, se cargan en modo ligero: al tamaño del icono, en 16 bits, solo cuando la lista se detiene y con una pequeña caché en disco (16 MB máx.) para no volver a extraer fotogramas de vídeo, iconos de APK o páginas de PDF.
  - Al desactivar Ultra RAM vuelve tu elección anterior.
- **Material 3 queda bloqueado** mientras Ultra RAM está activo, con una nota que explica por qué. Antes se podía activar dentro del modo y deshacía parte del ahorro. Si lo tenías activado así, se apaga al actualizar.

### 🖼️ Vista galería (por carpeta)
- Nueva opción en ⋮: **«Vista galería (esta carpeta)»**. Muestra fotos y vídeos en cuadrados grandes, sin nombres, para apreciar las miniaturas.
- Una etiqueta pequeña indica la resolución (**8K, 4K, 2K, 1080p, 720p**) sin tapar la imagen. Se lee solo la cabecera del archivo, en segundo plano.
- Solo afecta a esa carpeta. Las carpetas y otros archivos conservan su nombre.

### 📦 APK grandes
- Al tocar un APK pesado (1 GB) el diálogo se abre **al instante**. Antes la app comprobaba la firma leyendo el APK entero antes de mostrar nada.
- Nombre, icono, versión y SDK salen enseguida; la firma muestra «Comprobando…» y se completa cuando termina en segundo plano.

### 👆 Seleccionar archivos
- **Tocar el icono ya no selecciona**: abre el archivo, como tocar su nombre.
- Para seleccionar:
  - **desliza el dedo de lado sobre el icono**;
  - sigue arrastrando arriba o abajo para seleccionar varios, y la lista avanza sola en los bordes;
  - o **mantén pulsado el icono**.
- Mantener pulsado el resto de la fila sigue abriendo el menú.

### ↩️ El «..» actuaba en el otro panel
- Tras borrar archivos, el «..», abrir o seleccionar podía actuar en el panel contrario. Los dos paneles comparten las filas recicladas para ahorrar memoria, y cada fila recordaba el panel que la creó. Ahora cada toque actúa siempre en el panel donde está la fila.


# OpenManager v2.0.19: Lector de PDF Mejorado y «Atrás» Siempre en el Panel Correcto

### 📄 Lector de PDF
- **Zoom de todo el documento.** Al pellizcar se ampliaba solo una página. Ahora se amplía el documento entero, como en un lector de verdad:
  - el zoom sigue a los dedos;
  - te puedes mover a los lados y seguir bajando con todas las páginas ampliadas;
  - doble toque amplía o vuelve al tamaño normal.
- **Texto nítido al ampliar.** Cuando el zoom se detiene, las páginas que ves se renderizan de nuevo a esa resolución, en lugar de estirar la imagen. Al volver al tamaño normal se libera esa memoria. En móviles con poca memoria o Android 6–7 el detalle máximo es menor, para no cerrarse nunca.
- **Mantener la pantalla encendida**: nueva opción en el menú ⋮ del lector. Se recuerda para la próxima vez.
- **Recuerda la última página de cada PDF** (hasta 300 documentos). Al reabrirlo continúas donde lo dejaste, con un botón «Desde el principio». Si el archivo cambia, empieza desde la página 1.
- En modo paginado cada página sigue teniendo su propio zoom.

### ↩️ «Atrás» en el panel correcto
- A veces el botón Atrás actuaba sobre el **otro** panel: por ejemplo, quitaba la selección o la búsqueda del panel de al lado en vez de subir de carpeta en el que estabas usando. Ahora Atrás actúa **solo** sobre el panel activo.

### 🌐 Idioma en Android 12 y anteriores
- Se comprueba en un emulador Android 12 que elegir el chino desde Ajustes → Idioma cambia toda la app (ajustes, pantalla principal y menú lateral), también tras cerrarla y volver a abrirla.


# OpenManager v2.0.18: Marcadores en la Pantalla de Inicio, Botón Adelante y Todo en tu Idioma

### 🔖 Marcadores
- **Añadir a la pantalla de inicio** (petición de la issue #3, como en MT Manager): mantén pulsado un marcador en el panel de marcadores o en el menú lateral. Aparece su menú con «Añadir a la pantalla de inicio», que crea un icono que abre esa carpeta directamente.
- En el panel de marcadores:
  - mantener pulsado sin moverse abre el menú del marcador;
  - mantener pulsado y arrastrar sigue sirviendo para ordenar.
- El menú del marcador es igual en el panel y en el menú lateral: abrir en el otro panel, añadir a la pantalla de inicio, editar y quitar (con deshacer).

### ➡️ Botón Adelante
- El botón **›** de la barra inferior no hacía nada. Ahora vuelve a la carpeta de la que saliste con **‹**, en el mismo punto de la lista.
- Cuando no hay adonde avanzar, el botón se ve atenuado.

### 🌐 Toda la app en tu idioma
- Unos 150 textos estaban escritos a mano en español o en inglés y no salían en tu idioma. Ahora están en los 7 idiomas (inglés, español, chino, ruso, portugués, indonesio y vietnamita), entre ellos:
  - el diálogo de permiso del primer arranque;
  - los nombres por defecto al crear o renombrar;
  - los avisos de seguridad de particiones;
  - el instalador de APK: errores de instalación, firma diferente, targetSdk bajo;
  - el progreso de Apktool, la edición rápida y el inyector;
  - la búsqueda de texto y de duplicados;
  - los editores ARSC, DEX y HEX;
  - los detalles de apps;
  - las notificaciones de scripts;
  - el entorno Linux de la terminal;
  - las etiquetas de información del APK;
  - el texto de privacidad.
- Los motivos de fallo de instalación de APK antes salían solo en español o en inglés. Ahora salen en cualquiera de los 7 idiomas.


# OpenManager v2.0.17: Panel de Marcadores

### 🔖 Marcadores (issue #3)
- **Los marcadores ya se pueden ver y abrir.** Antes se podían añadir, pero no aparecían en ningún sitio: el panel que prometía Ajustes no existía.
- **Panel de marcadores al estilo MT Manager**, con tres formas de abrirlo:
  - deslizando hacia arriba sobre la barra inferior;
  - desde ⋮ → **Marcadores**;
  - manteniendo pulsado el botón de inicio.
- En el panel:
  - toca un marcador para abrirlo;
  - mantén pulsado y arrastra para ordenarlos;
  - con ⋮ puedes **abrirlo en el otro panel**, editarlo (nombre y carpeta) o quitarlo, con opción de **deshacer**.
  - La primera fila añade o quita la carpeta en la que estás.
- **Menú lateral:** nueva sección **Marcadores**. Toca para abrir; mantén pulsado para gestionarlos.
- Con **«Abrir marcadores en el lado del gesto»** (activado por defecto), deslizar sobre la mitad izquierda o derecha de la barra abre el marcador en ese panel.
- **«Añadir nuevos marcadores arriba»** ahora funciona. Antes el ajuste existía, pero no hacía nada.
- Una carpeta ya guardada no se duplica. Al añadir un marcador, el aviso explica dónde encontrarlo.
- Los textos de Ajustes ya no hablan de «grupos» de marcadores que no existen.

### 🌐 Idiomas
- La opción de archivos ocultos del menú ⋮ salía siempre en español. Ahora usa tu idioma y muestra una casilla con su estado.
- Tres textos salían siempre en español o en inglés, fuera cual fuera tu idioma; ahora salen en el tuyo:
  - el subtítulo de la lista («Carpetas: 14  Archivos: 0  Disk: …»);
  - el espacio en disco;
  - el contenido de una carpeta en Propiedades.


# OpenManager v2.0.16: La VPS Aguanta los Cortes de Red

### 🖥️ Archivos de la VPS tras un corte de red
- **Corregido el error `src.length=1 srcPos=0 dst.length=256 dstPos=-4`.** Venía de un fallo de la librería SSH (sshj): si un envío fallaba a mitad (cambio de Wi-Fi a datos, red caída), el canal de archivos quedaba roto por dentro y la app lo seguía usando, así que cada operación devolvía ese error.
- **Por qué se cerraba también la terminal:** al cerrar ese canal roto, la librería fallaba en su hilo de lectura y tumbaba la conexión SSH entera. Ahora el canal roto se cierra de forma segura, en segundo plano y sin bloquear la lista.
- **Recuperación automática:** un canal que falla no se vuelve a usar. Las lecturas (listar, ver propiedades, abrir) se repiten una vez en un canal nuevo, y si la conexión de la terminal murió, en una propia. Los cambios (crear, borrar, renombrar) no se repiten si pudieron llegar al servidor, para no hacerlos dos veces.
- Si no se puede recuperar, el mensaje es claro y en tu idioma ("Se perdió la conexión con Mi VPS…") en vez del error interno.
- Salir de una carpeta mientras carga ya no se confunde con un corte y no provoca reconexiones.
- **Terminal:** si la conexión muere al enviar una tecla, la sesión se marca como terminada (con su opción de reconectar) en vez de quedarse congelada sin responder.


# OpenManager v2.0.15: Archivos de la VPS Arreglados, Apariencia sin Fallos y APK más Ligero

### 🖥️ Archivos de la VPS: ver, crear y sin lag
- **Corregido: no se podía crear, pegar, mover, renombrar ni borrar en la VPS** (ni en SMB, FTP o WebDAV). La app comprobaba los permisos mirando la carpeta con ese nombre **en el móvil** (por ejemplo `/root`), que nunca es escribible, y bloqueaba la operación. Ahora en un servidor se intenta la operación y, si el servidor la rechaza, se muestra su motivo real.
- **Misma conexión que la terminal**: los archivos se abren como un canal SFTP sobre la sesión SSH ya iniciada. No hay un segundo inicio de sesión, la app no vuelve a pedir la contraseña ni la clave del servidor, y funciona también en servidores que solo aceptan la contraseña por *keyboard-interactive* (como Ubuntu en la nube), donde antes fallaba.
- Si esa conexión cae, se abre una propia que ahora también prueba *keyboard-interactive*.
- **`/root` ya no parece vacía**: si una carpeta solo tiene archivos ocultos (`.bashrc`, `.ssh`…), lo indica y con un toque los muestra.
- **Menos lag**:
  - Las carpetas grandes con enlaces (como `/usr/bin`) se resuelven con muchas peticiones en paralelo.
  - Las miniaturas respetan el límite de tamaño y "Solo Wi-Fi" de Ajustes; antes descargaban imágenes enteras de cualquier tamaño.
- Los errores en la VPS explican lo ocurrido (sin permiso en el servidor o conexión perdida) y tienen un botón **Reintentar** que reconecta, en vez de ofrecer Root o Shizuku del móvil, que allí no sirven.
- La protección DFRoot del móvil ya no bloquea carpetas de la VPS como `/system` o `/data`.
- El panel de la VPS ya no muestra el espacio libre del móvil.


### 🎨 Apariencia
- **AMOLED (y los demás temas rápidos) siempre responde**: si la pantalla ya se veía así (por ejemplo "Sistema" con el móvil en oscuro y el fondo negro activado), al tocar AMOLED no se marcaba y parecía que no hacía nada.
- **Color de tema con Material 3**: antes se ignoraba y Material 3 usaba los colores del fondo de pantalla. Ahora el color elegido se aplica, con tonos para día y noche. El color por defecto sigue usando los del fondo de pantalla.
- **Modo Ultra RAM** activa también el tema clásico (sin Material 3) y el **fondo uniforme** de los paneles. Al desactivarlo vuelven tus elecciones anteriores (salvo las que cambiaste mientras estaba activo).

### 🗜️ Archivos comprimidos sin opciones que asusten
- Desaparece la sección con interruptores de CVE. La protección es automática y no se puede desactivar por error:
  - La limpieza de TAR (CVE-2026-15028, aún sin corregir en libarchive 3.8.8) está **siempre activa**.
  - Los **RAR5 se abren con normalidad**: el fallo CVE-2026-14164 ya está corregido en la libarchive 3.8.8 que lleva la app, y además se comprueba la cabecera antes de abrirlos.
- Un RAR dañado muestra un mensaje claro ("está dañado, no se abrió por seguridad") en vez de un código CVE.

### 🪶 Más ligero y más fácil de diagnosticar
- Imágenes en WebP sin pérdida (idénticas píxel a píxel): unos 460 KB menos.
- Las librerías ya no incluyen textos en ~50 idiomas que la app no tiene.
- En Android 11+, si el sistema cerró la app (bloqueo, fallo nativo o falta de memoria), se guarda un informe en la carpeta de logs al volver a abrirla.

---

# OpenManager v2.0.14: Ruso, Portugués, Indonesio y Vietnamita

### 🌍 Cuatro idiomas nuevos completos
- **Ruso**, **portugués (Brasil)**, **indonesio** y **vietnamita**: los ~2.200 textos propios de OpenManager (ajustes, herramientas, terminal, conexiones, visores, Dead Man…) ya están traducidos, igual que el chino simplificado en la v2.0.13.
- El vietnamita recibe además ~75 textos de Material Files que tenía sin traducir.
- Idiomas completos: inglés, español, chino simplificado, ruso, portugués (Brasil), indonesio y vietnamita.

### 🐞 Arreglo
- En español, el número de permisos de un APK con **un** permiso decía «No se requieren permisos».

### ✅ Verificado
- Un test impide que falte cualquier texto visible en alguno de esos idiomas o que tenga marcadores distintos.
- En el emulador se pone la app en cada idioma y se comprueba la pantalla de Ajustes.

---

# OpenManager v2.0.13: App en Chino Simplificado

### 🇨🇳 Chino simplificado completo (issue #2)
- Los ~2.200 textos propios de OpenManager (ajustes, herramientas, terminal, conexiones, visores, Dead Man…) solo existían en inglés y español. Con la app en chino simplificado casi todo seguía en inglés y parecía que el cambio de idioma no funcionaba. Ahora están todos traducidos.
- El estado de root de Ajustes ("No Root" / "Working") ya no está fijo en inglés.
- Un test unitario impide que vuelva a quedar un texto sin traducir al chino o con marcadores distintos; en el emulador se pone la app en chino y se comprueban Ajustes y el menú lateral.

### 🐞 Otros arreglos
- El editor ARSC mostraba sus textos en español aunque la app estuviera en inglés.
- El resumen al comparar archivos binarios perdía los saltos de línea.

---

# OpenManager v2.0.12: Fotos y Vídeo 4K Inteligentes

### 🖼️ Fotos grandes sin gastar memoria de más
- Las fotos claramente más grandes que la pantalla (fotos de 12 MP o más, capturas 4K) se muestran **por teselas**: una imagen base del tamaño de la pantalla y, al hacer zoom, solo la zona ampliada a resolución completa. Antes se cargaba la foto entera (33–48 MB cada una, más las vecinas).
- Las fotos de cámara con **rotación EXIF** se muestran derechas también en este modo.
- Los formatos que no admiten teselas (HEIC, AVIF…) se cargan como máximo al doble de la pantalla: siguen nítidos con zoom sin guardar el original completo.
- Si el decodificador por teselas falla, la foto se abre igualmente de la forma normal.

### 🎬 Vídeo 4K más fiable
- **Corregido**: en móviles con poca memoria para Java, un 4K podía cortarse a los pocos segundos por falta de memoria. El búfer ahora se ajusta a la memoria disponible.
- Al **arrastrar la barra** se ve el fotograma en tiempo real (fotogramas clave, rápidos incluso en 4K); al soltar, va al punto exacto.
- Los vídeos de más de 3 minutos **continúan donde los dejaste**.
- Si el móvil decodifica un vídeo grande por software y no da abasto, lo avisa una vez en vez de ir a saltos sin explicación.
- Las estadísticas indican si el decodificador es por hardware o por software.

### ✅ Verificado en el emulador
- 4K H.264 y 1080p HEVC se reproducen los 20 s completos, con fotogramas mostrados y sin errores.
- Foto de 12 MP con EXIF girado: teselas y orientación correcta; foto pequeña: carga normal.
- El APK no crece: sin librerías nuevas.

---

# OpenManager v2.0.11: Gestión desde el Navegador, Renombrado por Lotes y Comparar Archivos

### 🌐 Acceso desde el navegador
- Gestiona los archivos del móvil **desde el navegador de un PC**, una tablet u otro móvil conectado a la misma Wi-Fi. Está en **Conexiones → Este dispositivo → Acceso desde el navegador**.
- Desde la web puedes:
  - navegar por las carpetas;
  - ver fotos y vídeos (con avance y retroceso);
  - descargar uno o varios archivos;
  - **subir arrastrando archivos a la página**, con barra de progreso;
  - crear carpetas, renombrar y borrar.
- **Seguridad:**
  - cada vez que se inicia se genera un **código de 8 caracteres**, y 10 intentos fallidos bloquean el acceso;
  - solo se accede al almacenamiento del móvil;
  - lo que se sube nunca sobrescribe nada sin preguntar;
  - una página HTML subida no se ejecuta en el navegador.
- La notificación muestra la dirección y el código, con un botón **Detener**.
- No añade librerías: es un servidor propio muy ligero.

### ✏️ Renombrado por lotes
- Selecciona varios archivos y elige **Más → Renombrar por lotes**.
- **Plantilla** con `{name}` (nombre actual), `{n}` (número con los dígitos que quieras) y `{ext}` (extensión). Por ejemplo, `Viaje {n}` da `Viaje 01.jpg`, `Viaje 02.jpg`…
- **Buscar y reemplazar**, con expresiones regulares opcionales.
- **Mayúsculas y minúsculas:** igual, minúsculas, MAYÚSCULAS o Tipo Título.
- **Vista previa en vivo** de cada nombre, antiguo → nuevo, que marca los nombres vacíos, repetidos o que ya existen antes de renombrar nada.
- Se pueden intercambiar o desplazar nombres (`1.jpg` → `2.jpg` → `3.jpg`) sin pisar ningún archivo. Si algo falla, todo vuelve a como estaba.

### 🔍 Comparar archivos
- Selecciona dos archivos y elige **Más → Comparar**. También puedes elegir **Comparar con el otro panel** si en el otro panel hay un archivo con el mismo nombre.
- **Texto:** se muestran las líneas quitadas (rojo) y añadidas (verde) con contexto, y se pliegan los tramos sin cambios. Los botones **Cambio anterior / siguiente** saltan entre diferencias.
- Si solo cambian los finales de línea (CRLF/LF), lo indica.
- **Binarios:** tamaños, posición del primer byte distinto, número de bytes distintos y SHA-256 de ambos archivos.

### 🧪 Pruebas
- Los cierres de la herramienta de pruebas `uiautomator` ya no se cuentan como cierres de la app.

### ✅ Verificación
- En el emulador:
  - el renombrado por lotes convirtió `IMG_00x.jpg` en `Viaje 0x.jpg` en orden y dejó intacto `keep.txt`;
  - la comparación mostró `−1 +2` con la línea cambiada;
  - desde el runner, sin código la app solo mostró el inicio de sesión;
  - con el código se subió un archivo a `Download`, se listó, se descargó idéntico y se borró;
  - una ruta fuera del almacenamiento devolvió 403.

---

# OpenManager v2.0.10: Archivos de la VPS más Claros y Fiables

### 🗂️ Archivos de la VPS
- El panel de la VPS muestra **su nombre** delante de la ruta, por ejemplo `Mi VPS:/root/`, para no confundirlo con la raíz del móvil. En la barra de ruta, la raíz del servidor también aparece con ese nombre.
- **Solo se abre si la sesión sigue conectada**. Si no lo está, se ofrece **Reconectar** en lugar de un error.
- Antes de abrir el explorador se comprueba que la carpeta **se puede leer**.
- Si la conexión quedó colgada (cambio de Wi-Fi a datos, reinicio del servidor), la app abre una conexión nueva automáticamente. Antes reutilizaba la conexión muerta y salía un error interno como `src.length=1 … dstPos=-4`.
- Los errores se explican con claridad: contraseña incorrecta, servidor que no responde, sin permiso para la carpeta o conexión perdida.
- Si escribes la contraseña otra vez, se usa la nueva, no una anterior equivocada.

### 🏠 Botón de inicio
- En la barra inferior, la flecha "subir" pasa a ser una **casa** que lleva al inicio **del panel activo**:
  - en el móvil, a su carpeta de inicio (el almacenamiento, salvo que la cambies en ajustes);
  - en la VPS, a la carpeta personal del usuario en el servidor.
- Para subir una carpeta sigue estando la flecha de la barra superior.

### ✅ Verificación
- En el emulador, contra un OpenSSH real:
  - el panel mostró `CI OpenSSH:/home/omtest/probe/`;
  - la casa llevó a `/home/omtest`;
  - la foto de la VPS se abrió en el visor;
  - con dos "atrás" se volvió a la sesión.

---

# OpenManager v2.0.9: Seguridad Root más Sólida y Avisos de Actualización Fiables

### 🔔 Actualizaciones automáticas
- El aviso de nueva versión ahora aparece **cada vez que abres la app**, también cuando Android la tenía en memoria. Antes solo se comprobaba al abrirla desde cero.
- **Funciona también con el modo Ultra RAM**, que antes desactivaba la comprobación por completo.
- La pausa entre comprobaciones bajó de 2 horas a 15 minutos. Cada comprobación es una petición mínima a GitHub.
- Si la versión acaba de publicarse y su APK aún se está subiendo, la app espera al archivo en lugar de ofrecer una descarga que fallaría, y vuelve a mirar la próxima vez que la abras.
- Si el aviso se cierra porque giraste la pantalla o Android cerró la app en segundo plano, vuelve a mostrarse.
- "Más tarde" se respeta: no vuelve a preguntar al momento.

### 🛡️ Sin root: sin interrupciones
- Ya no aparece ninguna confirmación al ejecutar scripts sin root, tampoco para rutas como `/data/data`: Android ya las protege.
- Solo se pide confirmación ante un **borrado masivo**: todo el almacenamiento, una carpeta principal (DCIM, Download, WhatsApp…) o más de 5.000 archivos.

### 🔐 Con root
- **DFRoot** bloquea cualquier cambio en el sistema o el arranque, no solo los borrados: `mv`, `cp`, `chmod`, `chown`, `chcon`, `ln -f`, `truncate` y remontar `/` o `/system` con escritura.
- **Dead Man** bloquea acciones catastróficas como `chmod -R 777 /` o mover `/system/bin`.
- Los scripts con root ya no preguntan en cada `rm`, salvo que elijas "Preguntar" para ese script.

### 🧩 Módulos del kernel (`.ko`)
- Antes de cargarlos se muestra qué son: nombre, autor, para qué kernel están compilados y si están firmados.
- Se bloquean si son de otro kernel u otra CPU, también con `insmod -f`.
- Con DFRoot se bloquean además si acceden a las particiones.

### 🧱 Binarios ELF y scripts como root
- Con Dead Man o DFRoot activos se ejecutan **aislados**: sin acceso a las particiones y con el sistema en solo lectura, solo para ese programa. El resto del teléfono no se ve afectado.
- Si el aislamiento no se puede garantizar, no se monta nada.
- Con DFRoot, un binario que carga código en el kernel no se ejecuta, porque ningún aislamiento lo contiene.

### 🔒 Otros
- Los comandos de prueba internos ya no se registran en la versión publicada.

### ✅ Verificación
- En el emulador, la app antigua ofreció la actualización con el modo Ultra RAM activado, respetó "Más tarde" y volvió a ofrecerla al reabrirla desde memoria. Después se instaló encima conservando los datos.
- Sin root, un borrado normal no pidió nada; uno de 5.200 archivos pidió confirmación y "Bloquear" los conservó.
- El aislamiento se probó con root real en el kernel de Android: dentro no había particiones y `/system` estaba en solo lectura; fuera, todo siguió igual.

---

# OpenManager v2.0.8: Archivos de la VPS junto a los del Móvil

### 🗂️ Explorador de la VPS desde la terminal
- En una sesión SSH, **toca el chip de carpeta** (el que muestra `usuario@servidor: ~/carpeta`) o elige **Archivos de la VPS** en el menú ⋮.
- Se abre el explorador de doble panel: **la VPS en un lado**, empezando en la carpeta donde está la terminal, y **los archivos del móvil en el otro**, para copiar o mover en ambos sentidos.
- **Fotos, música, vídeo y texto** de la VPS se abren con los visores de la app.
- Usa la clave o la contraseña del perfil. Si la contraseña no está guardada, se pide una vez y solo se guarda en memoria.
- La identidad del servidor se verifica igual que en la terminal.
- **Atrás** desde la carpeta inicial vuelve directamente a la sesión SSH.
- Mantener pulsado el chip sigue copiando la ruta.

### 📦 Peso
- No añade ninguna librería: reutiliza el cliente SFTP que ya incluía la app.

### ✅ Verificación
- En el emulador, contra un OpenSSH real:
  - el chip abre `~/probe` del servidor;
  - el otro panel muestra el almacenamiento del móvil;
  - una foto de la VPS se ve en el visor;
  - con dos "atrás" se vuelve a la sesión.

---

# OpenManager v2.0.7: Abrir Archivos desde Otras Apps con un Toque

### 📂 Abrir desde otras apps
- OpenManager aparece **una sola vez** en "Abrir con", con el nombre de lo que hará: **Ver PDF**, **Ver imagen**, **Reproducir vídeo**, **Reproducir audio**, **Abrir texto** o **Ver documento**. Antes salían dos entradas (por ejemplo "OpenManager" y "Visor PDF").
- El archivo se abre **directamente** en su visor, sin pasos intermedios.
- **Atrás te deja en el explorador con el archivo seleccionado**, listo para guardarlo, copiarlo o moverlo al otro panel.
- Comprimidos, APK y otros tipos aparecen como **Abrir en OpenManager** y van al explorador, donde están sus herramientas.
- Si el texto tiene cambios sin guardar, se pregunta antes de salir, como siempre.

### 🗂️ Archivos recibidos sin ruta (WhatsApp, Telegram, Gmail…)
- Se copian a una carpeta **Recibidos** de la app en lugar de llenar `Descargas`, y las copias se borran solas a los 7 días. Un aviso indica que la copia es temporal: cópiala o muévela para conservarla.

### 🖼️ Explorador
- Las fotos abiertas desde el explorador van directas al visor integrado, deslizando entre las de la carpeta.
- "Abrir con otra app" desde el visor de PDF ya no ofrece al propio OpenManager.

### ✅ Verificación
- En el emulador: PDF, imagen y texto aparecen una sola vez en "Abrir con", abren en su visor y al volver atrás se muestran seleccionados en el explorador.

---

# OpenManager v2.0.6: Varias Sesiones a la Vez, Claves SSH en un Toque, SFTP Verificado y Arranque más Rápido

### 🔑 Claves SSH sin salir del móvil (algo que MT Manager no tiene)
- **Generar clave Ed25519** en el editor de perfiles, en formato OpenSSH estándar (compatible con `ssh-keygen`, PuTTYgen y Termux) y guardada cifrada con el Keystore de Android.
- **Ver clave pública** con botones para copiarla o copiar el comando de instalación.
- **Entrar con clave (sin contraseña)**, desde el menú de una sesión SSH abierta: instala la clave en `~/.ssh/authorized_keys` del servidor con los permisos correctos y cambia el perfil a clave. La contraseña guardada queda de respaldo.

### 🧵 Varias sesiones y scripts a la vez
- Lanzar un script, una shell o una conexión SSH ya **no termina la que estaba en marcha**.
- La cápsula de sesión (`SH ▾`) lista todas las sesiones (● en marcha, ○ terminada) para cambiar entre ellas o **Cerrar esta sesión**.
- Al lanzar un script con otro en marcha se ofrece **Ejecutar a la vez**.
- La notificación sigue mientras quede alguna sesión activa.

### ⌨️ Terminal
- **Barra de escritura** (⋮ en la barra de teclas): escribes la línea en el móvil, con las sugerencias del teclado y sin esperar a la red, y la envías entera. El texto de varias líneas llega como un solo bloque a Claude, vim, etc.
- **Historial estable con wifi lento**: leer el historial ya no salta al final con cada trozo de salida que llega, ni da saltos enormes hacia arriba al deslizar. Al escribir vuelve sola al prompt.

### 🔐 Seguridad y estabilidad
- **SFTP verifica la identidad del servidor**: antes aceptaba cualquier clave, de modo que un equipo de la misma red podía hacerse pasar por el servidor. Ahora usa la misma comprobación de huella que la terminal SSH, y el aviso aparece en cualquier pantalla.
- **Autoactualización arreglada**: la actualización descargada se abre directamente en el instalador del sistema. Antes Android preguntaba "Abrir con" y, si se elegía OpenManager, no se instalaba. *Al actualizar desde la v2.0.5 o anterior todavía puede aparecer: elige "Instalador de paquetes".*

### ⚡ Rendimiento
- **Arranque más rápido**: el registro de BouncyCastle (unos 230–1.000 ms en el emulador) ya no bloquea la primera pantalla. Los pasos de inicio del hilo principal suman ahora 70–170 ms.

### ✅ Verificación
- En el emulador contra un OpenSSH real: la clave se generó, se instaló desde la sesión y el servidor registró **"Accepted publickey"** en la reconexión.
- Dos scripts avanzando a la vez y la barra de escritura enviando comandos.
- La app compilada como versión antigua se actualizó sola a la última release.
- Tests unitarios del generador de claves: la clave producida la lee el mismo parser que inicia sesión.

---

# OpenManager v2.0.5: Apps en Ejecución más Ligera y Agrupada, y Barra de la Terminal de VPS Rediseñada

### 📊 Apps en ejecución
- **Mucho menos consumo**: la lista de apps instaladas y sus nombres se guardan en caché durante 60 s, en lugar de pedírselos al sistema en cada refresco (cada 2,5 s). Ese coste era lo que hacía que OpenManager se marcara a sí mismo con más del 50% de CPU. Al refrescar a mano se actualiza al momento.
- **Una fila por app**: los procesos de una misma app (por ejemplo `com.y.om` y `com.y.om:root:0`) se agrupan con la memoria sumada y el número de procesos, y "Finalizar" termina todos. Se puede desactivar en ⋮ › *Agrupar procesos por app*.
- **Más seguro**: aviso antes de finalizar el propio OpenManager o un proceso del sistema que podría reiniciar el dispositivo. Con Shizuku ya no se informa de un éxito que no se puede comprobar.
- **Sin root ni Shizuku**: con el permiso *Acceso a datos de uso* aparecen las apps activas en los últimos 30 minutos (etiqueta **RECIENTE**), con acceso directo a su ficha para forzar la detención.

### 🔐 Terminal de VPS (SSH / Telnet)
- El escudo de auditoría de scripts se sustituye por **Conexión** (candado): protocolo, servidor, software del servidor, método de inicio de sesión, clave y huella del servidor (verificada o nueva), algoritmos negociados (cifrado, intercambio de claves, MAC), tiempo conectado y latencia estimada. Incluye *Copiar huella* y *Desconectar*.
- El botón rojo ahora es una **✕ que desconecta y cierra la terminal de un toque**, sin menú de Ctrl+C.
- **Copiar** pasa al menú ⋮ (también en la terminal local).

### ✅ Verificación
- 28 comprobaciones de punta a punta en el emulador contra un servidor OpenSSH real, incluidos el diálogo de conexión y el cierre de un toque, y tests nuevos de agrupación de procesos.

---

# OpenManager v2.0.4: Protección Real de Comandos, Dead Man y DFRoot Reconstruidos y Nueva Auditoría

### 🛡️ Los borrados se deciden ANTES de ejecutarse
- **"Preguntar" ahora espera de verdad**: antes, el `rm` vigilado borraba igualmente y el diálogo aparecía cuando el archivo ya no existía. Ahora el comando se detiene hasta que respondes **Permitir**, **Bloquear** o **Permitir todo (sesión)**. Si la terminal no está en pantalla, llega una notificación con los mismos botones; sin respuesta en 90 s, se bloquea.
- **Más comandos vigilados**: `rm`, `rmdir`, `unlink`, `find -delete`/`-exec rm`, `busybox`/`toybox rm`, `dd` hacia dispositivos y herramientas de formateo (`mkfs`, `mke2fs`, `wipefs`, `blkdiscard`, `flash_image`).
- **Los scripts quedan protegidos**: antes, un script lanzado con `sh script.sh` no cargaba la vigilancia. Ahora sí, y también las sesiones root, aunque `su` borre las variables de entorno.
- **Tu terminal queda limpia**: ya no aparecen marcas `[OM_TRACER:...]`; solo se muestra un mensaje cuando algo se bloquea.
- Lo que escribes tú a mano y los scripts internos de `pkg`/`apt` no te preguntan; Dead Man y DFRoot siguen protegiendo siempre.

### ☠️ Dead Man y DFRoot sin huecos ni falsos positivos
- Cada ruta se resuelve con la carpeta actual del shell, `..`, comodines y enlaces simbólicos, y se compara por segmentos completos:
  - **Antes no se detectaba**: `cd / && rm -rf *`, `rm -rf ../../system`, `busybox rm -rf /vendor`, `find / -exec rm` o un enlace en `/sdcard` que apunta a `/system`. Ahora se bloquean.
  - **Antes se bloqueaba sin motivo**: `rm -rf /sdcard/tmp`, o archivos tuyos dentro de carpetas llamadas `system` o `vendor`, o llamados `init` o `fstab.txt`. Ahora se permiten.
- El explorador usa el mismo clasificador para proteger edición, renombrado y permisos.
- Cuando algo se bloquea, la terminal muestra la insignia de calavera sin ventanas que interrumpan; al tocarla se abre la auditoría.

### 📋 Auditoría nueva (cómoda y útil)
- Hoja inferior que respeta el tema claro, oscuro y AMOLED, con:
  - Estado de Dead Man y DFRoot.
  - La opción **Preguntar / Bloquear / Permitir** del script, que ahora se aplica al momento, incluso con el script en marcha.
  - La **actividad real en vivo**: comando, rutas afectadas y por qué se permitió o bloqueó.
- Análisis estático del script y muestreo de llamadas al sistema en secciones plegables.
- Se eliminó la telemetría inventada (falsas ráfagas de syscalls) y el muestreo que vaciaba el registro en segundos.

### ✅ Verificación
- 26 comprobaciones de punta a punta en el emulador: el archivo sigue existiendo mientras se pregunta, Bloquear lo conserva y el script continúa, Permitir lo borra, Dead Man bloquea una ruta relativa a `/system` sin preguntar, y no hay crashes.
- Más de 350 tests unitarios, entre ellos los nuevos del clasificador de rutas.

---

# OpenManager v2.0.3: Corrección del Botón Atrás en Doble Panel, Ruta de la VPS al Reabrir y Barra de Teclas Configurable

### 🐞 Correcciones
- **El botón Atrás actuaba en el panel equivocado**: ahora, al tocar cualquier parte de un panel (ruta superior, carpeta vacía, pantalla de error de permisos y sus botones), ese panel pasa a ser el activo antes de procesar el toque. Antes solo ocurría al tocar la lista de archivos.
- **La sesión SSH mostraba `IP:puerto` al volver desde la notificación**: el chip de ruta conserva ahora la ubicación que envía el shell (`usuario@host: ~/carpeta`).

### ⌨️ Terminal más cómoda
- Se quita el control `− 14sp +`: el zoom se hace con dos dedos o con las teclas de volumen.
- Nuevo botón **⋮** en la barra de teclas para elegir entre **completa** (3 filas), **compacta** (1 fila con Esc, Tab, Ctrl, Alt, flechas, símbolos, ^C y ⌫) u **oculta** (con un ⋮ flotante para recuperarla). La elección queda guardada.

### ✅ Verificación
- 21 comprobaciones de punta a punta en CI contra servidores OpenSSH y Telnet reales, sin crashes.

---

# OpenManager v2.0.2: Escritura Instantánea con Eco Predictivo, Centro de Conexiones y Nuevo Reproductor de Vídeo 4K

### ⌨️ Escritura sin retardo en la terminal
- **Escritura instantánea (activada por defecto)**: cada tecla se envía al momento, sin que el teclado (Samsung, Gboard…) retenga la palabra hasta confirmarla. También vale cuando abres `ssh` a mano desde la terminal local.
- **Eco predictivo en SSH/Telnet (estilo mosh)**: lo que escribes aparece al instante, subrayado, mientras llega la respuesta del servidor, que luego lo confirma. Ideal para usar Claude, vim o la shell en un VPS lejano.
  - **Seguro con contraseñas**: solo se activa después de que el servidor haya devuelto la primera tecla de la línea, así que en los prompts sin eco (`sudo`, `passwd`) nunca se muestra nada.
  - En CI, con 150 ms de latencia añadida, se mostraron por adelantado 43 teclas y el servidor confirmó todas.
- Los dos interruptores están en **Ajustes de la terminal**.

### 🌐 Centro de Conexiones (sustituye a "FTP" en el menú lateral)
- Nueva entrada **Conexiones** debajo de Terminal, que reúne perfiles SSH/Telnet, servidores FTP, SFTP, SMB y WebDAV, y el servidor FTP de este dispositivo.
- El botón **+** abre un selector por categorías con iconos: *Terminal remoto* (SSH, Telnet), *Archivos remotos* (FTP, SFTP, SMB, WebDAV) y *Este dispositivo* (Servidor FTP).
- En el editor de perfiles, **Comandos al iniciar sesión** y **Barra de accesos directos** son ahora barras plegables: muestran un resumen y se abren al tocarlas.

### 🎬 Reproductor de vídeo nuevo (Media3 / ExoPlayer)
- Decodificador **por hardware**, con cambio automático a otro decodificador si el principal no acepta el vídeo (la causa típica de que un 4K "no se reproduzca").
- Salida por `SurfaceView` (del decodificador a la pantalla sin copias extra por GPU) y descarte de fotogramas tardíos para que el audio siga fluido en equipos justos de potencia.
- Los archivos locales y los `content://` se reproducen **sin copiarlos antes a la caché**.
- Búfer limitado: con un 4K, el heap Java bajó de 44 a 28 MB.
- Doble toque a los lados para ±10 s, velocidad de 0,5× a 2×, giro automático a horizontal, modo ajustar/llenar y panel de estadísticas (decodificador, resolución, FPS y fotogramas perdidos).

---

# OpenManager v2.0.1: Terminal SSH / Telnet con Perfiles, Modo Ultra RAM (< 20 MB por Pantalla) y Serie 2.0 Completa

### 🔐 Terminal SSH y Telnet con Perfiles
- **Mantén pulsado el botón Terminal** (panel lateral o menú de navegación) para elegir entre la terminal local, tus conexiones recientes, el gestor de perfiles o **+ Nueva conexión**.
- **Perfiles completos**: nombre, host/IP (IPv4/IPv6), puerto, usuario, contraseña o clave privada (OpenSSH / PEM / PuTTY, pegada o importada desde archivo) con frase opcional, comandos al iniciar sesión (p. ej. `tmux new -A -s main` y `cd ~/OpenManager`) y keepalive configurable.
- **Seguridad**: contraseñas, claves y frases se guardan cifradas con AES-256-GCM y una clave no exportable del **Android Keystore**. SSH verifica la huella del servidor (`SHA256:` como `ssh-keygen -lf`) en la primera conexión, y si la clave **cambia** muestra un aviso de posible ataque *man-in-the-middle* sin botón de aceptar con un toque.
- **Telnet seguro dentro de lo posible**: aviso claro de que viaja sin cifrar, confirmación para hosts fuera de la red local y usuario/contraseña escritos **solo** cuando el servidor muestra `login:` / `Password:`.
- **Colores reales**: PTY `xterm-256color` con soporte de 16, 256 colores y *truecolor*.
- **Escritura sin espera**: cada tecla se envía al instante (`TCP_NODELAY`, *flush* por pulsación y teclado en modo carácter a carácter). En la prueba automática, el comando escrito llegó al servidor en ~250 ms, contando adb.
- **Barra de accesos directos**: botones de un toque sobre las teclas extra (`tmux`, `htop`, `cd OpenManager`, `git status`…) definidos por perfil.
- Reconexión rápida desde la cápsula de sesión (`SSH ▾` / `TELNET ▾`), sesión activa en segundo plano y redimensionado de ventana remoto.
- Verificado en CI contra servidores **OpenSSH** y **Telnet** reales: login, huella, reconexión sin volver a preguntar, bloqueo de clave cambiada, accesos directos, escritura y auto-login de Telnet.

### ⚡ Modo de Alto Rendimiento: Ultra RAM
- Con el modo activado, ninguna pantalla supera **20 MB** de memoria propia de la app (Java + nativa): explorador ~19 MB, ajustes ~17 MB, editor ~20 MB, apps instaladas ~12 MB, terminal ~14 MB.
- Arranque en frío del explorador ~2 veces más rápido (~0,9 s frente a ~1,8 s).
- Las filas de archivos usan vistas de icono ligeras, BouncyCastle se carga solo al usar SFTP/SSH/BKS, las listas de charsets e idiomas se construyen solo al abrirlas, los logos del panel Root/Shizuku se decodifican al tamaño visible y el explorador oculto libera sus filas al quedar tapado.
- Con el modo **apagado**, la app se comporta y se ve exactamente igual que antes.

## Incluido también en la serie 2.0

### 📦 Instalador, Firmado y Verificación Nativa para `.apks`, `.xapk` y `.apkm`
- **Instalación Directa sin Root (`PackageInstaller.Session`) y por Root / Shizuku (`pm install-create`)**:
  - Ahora al pulsar **Instalar** sobre un paquete `.apks`, `.xapk` o `.apkm` en `SplitApkDialogFragment` (o desde la lista de archivos), OpenManager extrae y transmite todos los splits APK en orden (`base.apk` primero) dentro de una sesión multi-APK real de Android.
  - Nuevo `SplitApkInstallReceiver` con diagnóstico claro en español e inglés para conflictos de firma, incompatibilidad de arquitectura/SDK, almacenamiento o bloqueo del sistema, y tematización completa del diálogo de splits para **Modo Claro / Oscuro / AMOLED** mostrando el recuento real de splits detectados.
- **Firmado y Verificación Multi-APK (`ApkSignerHelper`)**:
  - Al pulsar **Firmar** o **Verificar firma** en `.apks`, `.xapk` o `.apkm`, firma todos los splits internos conservando metadatos/OBB intactos (con nombre de salida `<nombre>_signed.<ext>`) y valida que todos los splits estén firmados coherentemente con el mismo certificado.

### 🤖 Compatibilidad Android 16 en APKs Clonados y AntiSplit
- **Saneado Avanzado de Manifest (`ApkQuickEditEngine`)**:
  - Al clonar un paquete ahora reescribe automáticamente `<provider android:authorities>`, `<permission>`, `<uses-permission>` propios, `taskAffinity`, nombres de clase relativos y elimina `sharedUserId`, evitando los bloqueos típicos de `"La app no se instaló"` en Android 15/16.
- **AntiSplit Alineado y Firmado Limpio (`AntiSplitEngine` + `ApkSignerHelper`)**:
  - Alineado ZIP a **16 KB (`16384`)** para `.so` sin comprimir cuando `extractNativeLibs="false"`, `resources.arsc` sin comprimir a 4 bytes, limpieza de `META-INF`/`stamp-cert-sha256` y re-firmado V1/V2/V3 con avisos de firma diferente o `targetSdk < 24` y flag `--bypass-low-target-sdk-block` en Root/Shizuku.

### 🐧 Expansión Linux Termex Propia y Limpieza Segura Post-Update
- **Constructor Propio de Termex (`TerminalExpansionManager`)**:
  - Descarga el bootstrap oficial de Termux y construye automáticamente un APK nativo firmado (`com.y.om.termex`) compatible con Android moderno, normalizando `.so.<ver>` y resolviendo enlaces simbólicos sin depender de servidores externos caídos.
- **Limpieza Automática de APKs de Actualización**:
  - `UpdateCleanupReceiver` (`MY_PACKAGE_REPLACED`) e inicio en frío eliminan de forma segura únicamente el `.apk` de actualización ya instalado (verificando firma y versión) e invalidan la caché de directorio.

### 🔄 Sistema de Actualizaciones Mejorado (Auto-Updates Activas por Defecto)
- **Activadas por Defecto y Apagables al Instante**:
  - Las auto-comprobaciones vienen habilitadas tras actualizar, con interruptor directo tanto en **Ajustes** como dentro del propio diálogo de nueva versión y botón **Omitir versión**.
- **Motor Resiliente con Caché `ETag` y Descargas Reanudables (`Range 206`)**:
  - Diferimiento de 2.5 s al iniciar, guarda atómica de concurrencia, velocidad en tiempo real/ETA, verificación mágica ZIP (`PK`) y del paquete antes de instalar, e instalación sin redescarga si el APK ya está completo en disco.

### 💻 Rediseño Profesional del Terminal HUD y Teclas Extra (`v2.0.75`)
- **Cápsula Interactiva de Sesión y Barra HUD Workstation (`44dp`)**:
  - La antigua burbuja plana `SHELL` ahora es una cápsula de estado viva (`SH ▾` / `ROOT # ▾` / `BASH ▾`) con punto e halo de estado en tiempo real, cambio rápido entre entorno **Sistema** y **Termex**, chip de ruta actual tocable para copiar al portapapeles (`CWD`), control segmentado de zoom (`- | 14sp | +`), contador en vivo de `PID · mm:ss` en la barra superior y botón dedicado de señal de parada (`SIGINT` / `SIGKILL`).
- **Teclas Extra 3D Táctiles y Modificadores Inteligentes (`TerminalExtraKeysView`)**:
  - Superficies biseladas con ripple acotado, borde superior de `1dp`, 3 filas ergonómicas con tecla `⌨` para mostrar/ocultar el teclado del sistema, toque simple (*one-shot*) y pulsación larga para bloqueo fijo (`LOCKED`) en `Ctrl`/`Alt`, repetición continua segura por umbral de desplazamiento (`scaledTouchSlop`) y adaptación automática al tema Claro / Oscuro / AMOLED.
- **Estabilidad de Renderizado VSYNC e Insets IME (`DetachableSessionClient`)**:
  - Consolidación de repintado por frame `postOnAnimation` con `AtomicBoolean`, lectura acotada de trazas (16 KB) para evitar fugas de memoria o bloqueos en ráfagas rápidas de salida, transición edge-to-edge con ajuste preciso al teclado (`ime()`), nuevo icono vectorial transparente `>_` (`ic_terminal_notification_24dp`) para barra de estado/notificaciones del terminal y diálogo de preferencias del terminal tematizado con `OpenManagerPalette`.

### 🎨 Tematización Global (Claro / Oscuro / AMOLED), Iconografía y Rendimiento
- **Rediseño Total de Ajustes (`SettingsFragment` + `SettingsUiLogic` + `AppearancePerformanceHubPreference`)**:
  - **Barra de Búsqueda Instantánea y Saltos Rápidos**: Busca cualquier ajuste al instante por título, descripción o sinónimos en español/inglés (`miniaturas`, `AMOLED`, `vectoriales`, `root`, `APK`…) con cápsulas de acceso directo por categoría (`⚡ Rendimiento`, `🎨 Apariencia`, `🛡️ Root y Seguridad`, `📁 Archivos`, `📦 APK`, `🌐 Red y Medios`, `ℹ️ Sistema`).
  - **Hub Interactivo de Apariencia y Rendimiento**: Selector directo de 1 toque para tema **Claro / Oscuro / AMOLED / Sistema** + **Color de acento**, con sección dedicada **⚡ Rendimiento Visual y Miniaturas** para alternar entre **Completo**, **Optimizado (pausar al deslizar)** y **Solo iconos vectoriales** más el modo UI fluido de bajo consumo.
  - **Iconos Semánticos en Cápsula y Vector Monocromo de Shizuku (`SettingsIconHelper` + `ic_shizuku`)**: Cada preferencia muestra un icono vectorial en tarjeta adaptada al tema activo (incluyendo nuevo vector limpio de Shizuku tipo silueta monocroma tintada correctamente en Claro/Oscuro/AMOLED), y los menús de selección se abren en tarjetas interactivas con iconos y descripciones claras.
  - **Optimización de RAM, Caches y Hilo UI (`CoilInitializer` + `AppInitializers` + `FileListActivity`/`Fragment` + `InstalledApps`/`RunningApps`)**: Límite de caché Coil al 15 % con decodificación `RGB_565`, recorte escalonado en `onTrimMemory`, eliminación de fuga de listener Shizuku al recrear vistas, estadísticas `StatFs` asíncronas en segundo plano y guardas para evitar re-aplicaciones redundantes de tema y barra de herramientas.
  - **Optimización del Motor de Lista y Directorios Grandes (`FileListEngine` + `FileListLiveData` + `FileListAdapter` + `FileListFragment`)**: Carga paralela en trozos para carpetas de gran tamaño (`ITEM_LOADER_EXECUTOR`), ordenación y *DiffUtil* en segundo plano (`Dispatchers.Default`), caché de instantáneas acotada por elementos totales (`DirectorySnapshotCache`), búsqueda de iconos `O(1)` (`FileIconHelper`), resolución de etiquetas de apps sin bloqueo en hilo UI (`AppMetadataCache`), formateo compacto sin ICU y caché por fila de estilos, fechas, descripciones y miniaturas con tamaño acotado.
- **`OpenManagerPalette.applyToDialogSurface` en el Explorador y Visor SQLite**:
  - Corregido el texto blanco ilegible sobre fondo blanco en listas desplegables (`item_dialog_action_with_icon`) al usar **Modo Claro**.
  - Adaptados automáticamente el menú contextual de archivos (`MtFileMenuHelper`), menú de herramientas, hoja inferior de creación (`+`), diálogo APK (`OpenApkDialogFragment`), propiedades de archivo, permisos, firma de APK y el **Visor SQLite** (con soporte de apertura desde `content://` y tablas adaptadas a Claro/Oscuro/AMOLED).

### 🛡️ Estabilidad en Visores, Cifrado y Herramientas de Archivo
- **Corrección de 4 Cierres en Visor PDF y DOCX**: Reemplazado `androidx.core.content.FileProvider` (no registrado) por `Paths.get(...).fileProviderUri` al compartir o abrir externamente documentos locales o temporales.
- **Cifrado/Descifrado AES-256 Seguro (`FileEncryptDecryptHelper`)**: Escritura en archivo temporal atómico antes de reemplazar el destino (evita perder un archivo existente si se introduce una contraseña incorrecta) y borrado en memoria de claves/contraseñas.
- **Rutas SAF/Root/Archivo y Prevención de ANRs/Fugas**: Migración de `FileSplitMergeHelper`, `FileSwapNamesHelper`, `ExportFileListHelper`, `CreateSymlinkHelper`, `FilePropertiesScriptTabFragment`, `OpenApkDialogFragment` (inspección de manifiesto/componentes dentro de ZIP/Root), `ApkSignerHelper` y `FileListActivity` a corrutinas en segundo plano con guardas de ciclo de vida (`bindToLifecycle` / `isUiAlive`), cancelación de alcance en `SuperuserStatusPreference` y sin hilos sueltos en el hilo principal.

---

# OpenManager v1.9.73: Apertura Inteligente de Archivos, Ubicaciones Complejas y Auditor Avanzado de Scripts/ELF v2

### 📂 Apertura Inteligente de Archivos y Ubicaciones Complejas
- **Enrutamiento Inteligente según Tipo de Archivo (`SmartOpenActivity`)**:
  - **PDF**: Al abrir o tocar un PDF (detectado por MIME, extensión `.pdf` o cabecera mágica `%PDF-`, incluso sin extensión o como `application/octet-stream`), se abre inmediatamente en el Lector de PDF integrado, incorporando además **Abrir ubicación** en su menú.
  - **Vídeos**: Muestra un diálogo para elegir entre **Ver video** (visor integrado con soporte directo de URIs `content://` y botón superior **Abrir ubicación**) o **Abrir ubicación**.
  - **Archivos comprimidos (`.zip`, `.rar`, `.7z`, etc.) y otros archivos**: Al abrir desde otras apps ya no entra al ZIP como carpeta sin retorno; abre la **carpeta contenedora** en el Panel A (preservando el Panel B intacto), desplaza y resalta el archivo visualmente. Al entrar manualmente a un ZIP y pulsar Atrás o `..`, regresa a la carpeta padre resaltando ese mismo archivo.
- **Resolución Multi-Estrategia de Ubicaciones Externas (`SmartUriPathResolver` & `SmartFileOpenEngine`)**:
  - Resuelve `file://`, URIs SAF (`ExternalStorageProvider`, `DownloadsProvider`, `MediaDocumentsProvider`), columna `_data`, descriptores del kernel (`/proc/self/fd/<fd>` normalizando `/mnt/user`, `/mnt/pass_through`, `/mnt/runtime`, `/data/media`, `/sdcard` y `/mnt/media_rw`) y prefijos de `FileProvider`. Si la ruta padre es inaccesible sin Root, importa de forma idempotente en `Download/OpenManager_Recibidos`.

### 🛡️ Auditor de Scripts y Binarios ELF de Kernel v2
- **Inspección de Código Máquina en ELF Stripped/Estáticos (`ElfInspector` + `SyscallResolver`)**:
  - Desensamblado rápido de llamadas directas al kernel en **AArch64 (`svc #0` + `movz x8/w8, #NR`)** y **x86_64 (`syscall` + `mov eax/rax, #NR`)**, ampliando la tabla de syscalls del kernel (`bpf`, `init_module`, `finit_module`, `delete_module`, `chroot`, `pivot_root`, `setns`, `unshare`, `memfd_create`, `capset`, `prctl`, `seccomp`).
  - Detección en una sola pasada $O(N)$ sin compilación repetitiva de regex, detección de segmentos **RWX / pila ejecutable**, empaquetado **UPX!**, binarios sin símbolos (`stripped`) y selección correcta de `/system/bin/linker` vs `linker64` según arquitectura 32/64-bit o estático.
- **Desofuscación y Endurecimiento del Auditor de Scripts (`ScriptRunnerHelper`)**:
  - Unión de líneas continuadas con `\`, desofuscación de comillas vacías/intercaladas (`r'm'`), escapes (`\rm`) e `$IFS`, bloqueo de condición de carrera en ejecución anticipada, lectura acotada y tematización completa para **Modo Claro / Oscuro / AMOLED**.

---

# OpenManager v1.9.72: Temas Globales (Claro, Oscuro y AMOLED), Rendimiento Visual y Mejoras en Apps en Ejecución

### 🎨 Apariencia Global y Temas (Claro, Oscuro por Defecto y AMOLED)
- **Tematización Completa en Toda la App**:
  - Se incorporó `OpenManagerPalette` y soporte global para **Modo claro**, **Modo oscuro** (conservado como predeterminado) y **Modo AMOLED** (`#000000` puro), aplicando automáticamente colores, barras del sistema, menús emergentes y colores de acento en el Explorador de doble panel, Cajón lateral, Diálogo de ruta rápida, Gestor de Apps (`InstalledAppsActivity`) y Apps en Ejecución (`RunningAppsActivity`).
- **Opciones Visuales de Rendimiento y Estabilidad**:
  - Nuevos ajustes configurables: **Contraste entre paneles** (estándar, alto o uniforme), **Modo visual fluido / bajo consumo** (desactiva animaciones/marquees pesados y amplía la caché de vistas), **Carga de miniaturas e iconos** (completa, pausada al deslizar rápido o solo iconos) y **Divisores en la lista de archivos**.
  - Enlazados también el escalado de filas/iconos/texto (`FILE_LIST_SIZE`), visualización de permisos POSIX en rutas fuera de almacenamiento compartido y formatos configurables de fecha y hora.

### ⚙️ Apps en Ejecución en Tiempo Real
- **Pestaña `SH`, CPU por Intervalo y Seguridad al Cerrar**:
  - Pestaña renombrada a **`SH`** con ruta completa visible al tocar scripts ejecutables, medición real de CPU (%) por intervalo en tiempo real con refresco automático estable y confirmación con espera de **3 segundos** antes de finalizar procesos/scripts `SH`.

---

# OpenManager v1.9.71: Utilidades Visuales de Estabilidad, Auditoría de Scripts/ELF, Gestor de Apps y Visores Endurecidos

### 🛡️ Nuevas Utilidades Visuales y Estabilidad Global
- **`UiStabilityUtils` y Ciclo de Vida Seguro**:
  - Se incorporaron helpers reutilizables (`isUiAlive`, `dismissSafely`, `bindToLifecycle`, `showSafeDialog`, `runWithProgressDialog`, `resolveThemeColor` y `applyEdgeToEdgeInsets`) para prevenir fugas de ventana (`WindowLeaked`), fallos al cerrar o rotar pantalla y superposiciones con barras del sistema.
  - Optimización de memoria y rendimiento general con limpieza automática de caché en `onTrimMemory`, precarga de metadatos en segundo plano, cierre seguro de descriptores (`ZipFile`, `ProviderFtpFile`) y cancelación de trabajos en `ViewHolder`.

### ⚙️ Apps en Ejecución, Gestor de Apps y Diálogo de APK
- **Apps en Ejecución**:
  - Corregido el icono del menú lateral, añadidos iconos diferenciados para binarios ELF/SH, medición y ordenamiento por uso de CPU (%) y pestaña/filtro exclusivo para scripts ejecutables (`SH/ELF`).
  - Rediseño más limpio en títulos, pestañas, barra de RAM y persistencia al descartar el banner de permisos.
- **Gestor de Apps y Diálogo APK**:
  - Menú organizado por categorías con acceso rápido a ubicaciones de APK y datos (`/data/data`, `Android/data`) junto a doble confirmación en Deshabilitar/Desinstalar.
  - Diálogo de APK simplificado sin desplazamiento horizontal: botón único de instalación inteligente (auto-root / Shizuku / sistema) y menú de opciones en 3 puntos.

### 🔍 Auditoría de Seguridad y Visores Endurecidos
- **Auditoría de Scripts y Binarios ELF**:
  - Corregido el diálogo de auditoría en blanco y reforzado el detector de scripts y binarios ELF de kernel para mostrar avisos claros y fiables.
- **Visores y Editores**:
  - Endurecimiento y mejoras visuales Day/Night e I/O en segundo plano en visores rápidos y dedicados (DEX, Hexadecimal, ARSC, SQLite, PDF, Imágenes, Audio/Vídeo, Editor de texto con Undo por lotes y DOCX sin solapamiento con la barra superior).

---

# OpenManager v1.9.70: Internacionalización Completa (EN/ES), Estabilidad del Editor e Icono Adaptativo Ajustado

### 🌍 Soporte Multi-Idioma Completo (Inglés por Defecto y Español)
- **Migración Integral de Interfaz y Motores**:
  - Se migraron todos los layouts XML, menús, diálogos, visores y helpers a recursos localizables (`932` claves `om_*` sincronizadas entre `values/strings.xml` en inglés y `values-es/strings.xml` en español).
  - Motores internos y analizadores (`SyscallResolver`, `ElfInspector`, `SuperuserDetector`, `ScriptRunnerHelper`, `AxmlEngine`, `ArscEngine`, entre otros) traducidos al inglés manteniendo compatibilidad completa con pruebas JVM.
  - Añadido `README_en.md` junto al selector de idioma integrado (`LocalePreference` y soporte por aplicación en Android 13+).

### 🛡️ Estabilidad y Corrección de Errores
- **Editor de Texto (`TextEditorFragment`)**:
  - Corregido el crash `UninitializedPropertyAccessException: lateinit property argsFile has not been initialized` al inicializar y validar `extraPath` en `onCreate()` antes de registrar `launchWhenStarted`.
- **Verificación Interactiva**:
  - Probado en dispositivo/emulador con navegación entre pantallas, apertura de editor e inyección de 200 eventos (`monkey`) sin cierres inesperados.

### 🎨 Ajuste Visual del Icono de Escritorio
- **Margen Seguro en Icono Adaptativo**:
  - Aumentado el `android:inset` de `launcher_icon_foreground_inset.xml` de `14%` a `22%` para evitar que el zoom y máscara de launchers modernos recorten los bordes del icono en el escritorio.

---

# OpenManager v1.9.69: Renovación Visual de Iconos (Sin Fondo Blanco y Diseño Variado por Pantalla)

### 🎨 Nuevos Iconos de Alta Definición con Fondo Transparente
- **Icono Principal de la App (Launcher / Escritorio)**:
  - Se adoptó la variante **Full Moderno** con efecto 3D, profundidad metálica, tarjeta translúcida y letras `OM` en relieve, adaptada a todas las densidades Android (`mdpi` a `xxxhdpi`) y al formato adaptativo.
- **Barra Lateral / Menú de Navegación (32dp)**:
  - Se integró la variante **Ultra Simple** en el encabezado del menú lateral para mantener máxima nitidez y legibilidad en tamaño compacto.
- **Pantalla "Acerca de"**:
  - Se incorporó la variante **Simple Variado** en alta resolución para el logotipo principal dentro de la vista *Acerca de*.
- **Eliminación Total de Fondos Blancos**:
  - Limpieza precisa de bordes y halos blancos con anti-aliasing suave para integrarse limpiamente sobre temas oscuros, claros y fondos del sistema.

---

# OpenManager v1.9.68: Limpieza y Filtrado Estricto de Notas de Actualización (Solo Versión Más Reciente y Cero Textos Largos de Versiones Antiguas)

### 🧹 Información Exclusiva de la Versión Más Reciente
- **Supresión Total de Versiones Antiguas Acumuladas**:
  - Al abrir el diálogo de actualización disponible, ahora se muestran únicamente las novedades de la versión más reciente que se va a instalar.
  - Se eliminó por completo la concatenación de versiones intermedias y notas pasadas, evitando paredes interminables de texto de 65 KB.
- **Formato Limpio y Legible (Sin Basura de Markdown)**:
  - Eliminación automática de hashes crudos (`#`, `##`, `###`), negritas con asteriscos (`**`) y comillas invertidas de código (`` ` ``).
  - Encabezados claros (`Título:`) y viñetas elegantes (`•` y sub-viñetas `▫`), preservando intactos los iconos de navegación `[<] [>] [+] [⇆] [↑]`.
  - Supresión del encabezado duplicado con el nombre de versión dentro del registro de cambios.

### ⚙️ Automatización en CI
- **Publicación Aislada por Tag**:
  - El flujo de trabajo en GitHub Actions ahora extrae de forma automática y estricta únicamente la sección de la versión específica (`$TAG`), garantizando que los releases oficiales contengan únicamente sus notas correspondientes.

---

# OpenManager v1.9.67: Perfeccionamiento de Escala, Adaptación Dinámica a Gestos / 3 Botones, Barra Superior Compacta (44dp) y Compatibilidad de Recortes (Notch/Cutout)

### 📐 Adaptación Dinámica de la Barra Inferior a Botones y Gestos del Sistema
- **Cero Superposición en Navegación Clásica (3 Botones)**:
  - Se eliminó por completo el problema donde la barra de navegación del sistema (atrás, inicio, recientes) cubría los botones inferiores de OpenManager (`[<] [>] [+] [⇆] [↑]` y la barra de selección múltiple).
  - La barra inferior ahora calcula e incorpora en tiempo real el valor exacto de `navigationBars().bottom`, elevando los botones a una zona completamente libre y extendiendo el fondo oscuro (`#202020`) de forma continua hasta el borde inferior de la pantalla.
- **Transición Fluida entre Gestos y 3 Botones**:
  - Detección inmediata mediante `OnApplyWindowInsetsListener`: si el usuario cambia el estilo de navegación en los ajustes del sistema o rota la pantalla, la interfaz se reconfigura al instante sin necesidad de reiniciar la aplicación.
  - El ajuste manual «Agregar margen inferior» en Configuración funciona ahora como un incremento personalizado opcional, sin romper la geometría nativa del dispositivo.
  - Cierre automático de márgenes cuando se despliega el teclado virtual (IME).

### 📏 Optimización y Compactación de la Barra Superior ("Barra de arriba muy grande")
- **Diseño Compacto MT-Style de 44dp**:
  - Se redujo la altura de la barra superior principal (`mainToolbar`) de 56dp a 44dp (ahorrando 12dp de espacio vertical muerto y aumentando el área útil para los listados de archivos).
  - Los botones de navegación (`Atrás` y `Más opciones`) se rediseñaron a 38dp con iconos nítidos centrados.
  - La tipografía de la ruta (`13.5sp` en negrita) y subtítulo de estadísticas (`10sp`) se calibraron para máxima legibilidad sin desperdiciar altura.
  - La cabecera del cajón lateral (`layoutDrawerHeader`) adopta también la escala compacta de 44dp, corrigiendo el padding duplicado en capas de personalización OEM.

### 📱 Pantalla Completa, Visores y Diálogos
- **Visor DOCX / Word**:
  - Barra de herramientas compacta de 44dp.
  - Insets de recorte (punch-hole / notch) y barra de navegación aplicados a la vista de lectura web para que los párrafos finales nunca queden tapados.
- **Visor PDF**:
  - Barra de herramientas compacta de 44dp.
  - Ajuste dinámico de elevación del indicador de página flotante (`pageBadge`) sobre la barra de navegación de 3 botones.
- **Editor de Texto**:
  - Barra superior de 44dp y tira de estado MT a 26dp, maximizando el espacio de código y protegiendo los bordes horizontales contra notch en orientación horizontal.
- **Hoja de Opciones de Creación («Crear nuevo»)**:
  - Insets inferiores aplicados al BottomSheet para garantizar que todas las opciones (Carpeta, Archivo, ZIP y Keystore) sean 100% accesibles.

---

# OpenManager v1.9.66: Sistema de Actualización Inteligente Multi-Versión, Bypass de Rate Limit y Changelog Acumulativo

### 🚀 Detección Multi-Versión Inteligente (Sin Depender de la Etiqueta "Latest")
- **Consulta de Releases Múltiples**:
  - Se optimizó la consulta a la API de GitHub para recuperar el listado completo de versiones recientes (`/repos/uamo11/OpenManager/releases?per_page=20`) en lugar de limitarse al endpoint singular `/releases/latest`.
  - El sistema compara semánticamente cada versión devuelta (`isVersionNewer`), seleccionando con precisión matemática la versión más alta y moderna disponible, evitando que versiones intermedias queden ocultas si GitHub no las marcó como "latest".
  - Filtro automático de pre-lanzamientos y borradores («drafts»).

### 🛡️ Resiliencia Total: Bypass de Rate Limit de GitHub (HTTP 403) con Feed Atom
- **Tolerancia a Fallos y Mecanismo de Respaldo Zero-Rate-Limit**:
  - Si la API REST de GitHub devuelve error de límite de peticiones (HTTP 403 Rate Limit Exceeded) o fallo de red, el actualizador cambia instantáneamente y sin intervención del usuario al feed público Atom (`https://github.com/uamo11/OpenManager/releases.atom`).
  - El feed Atom no tiene límites de peticiones anónimas y se sirve desde la CDN global de GitHub, garantizando que el usuario siempre pueda comprobar y descargar actualizaciones.
  - Extracción y reconstrucción garantizada de enlaces directos a las APKs oficiales (`OpenManager-{version}-release.apk` y `OpenManager-{version}-debug.apk`).

### 📋 Historial de Cambios Acumulativo (Multi-Release Changelog)
- **Visualización Completa de Todas las Novedades Intermedias**:
  - Al actualizar desde versiones más antiguas (por ejemplo, desde v1.9.55 hacia v1.9.66), el diálogo compila y concatena cronológicamente las notas de versión de todas las versiones intermedias.
  - El usuario puede leer exactamente qué funciones, correcciones y novedades se han agregado en cada entrega desde su versión actual.

### 🎨 Perfeccionamiento Estético del Diálogo de Actualización
- **Botón de Descarga Destacado y A Ancho Completo**:
  - El botón principal «Descargar e instalar» se presenta en un contenedor Material prominente a ancho completo con icono y fondo verde de alta visibilidad, impidiendo que el texto se comprima o corte en cualquier tamaño de pantalla.
  - Botones secundarios «Más tarde» y «Ver en GitHub» dispuestos de manera simétrica en la barra inferior.
  - Desplazamiento fluido y lectura limpia del registro de cambios.

---

# OpenManager v1.9.65: Lector Nativo de Documentos Word (.docx y .doc), Temas de Lectura, Búsqueda y Zoom

### 📄 Motor de Lectura Nativo de Archivos Word (.docx)
- **Descompresión y Renderizado Rápido sin Dependencias Externas**:
  - Implementado motor propio de lectura OOXML (`DocxDocumentEngine.kt`) que procesa `word/document.xml`, relaciones (`_rels`) y recursos multimedia (`word/media/*`).
  - Soporte completo para párrafos, jerarquías de encabezados (Título 1, Título 2, Título 3), listas numeradas y con viñetas, tablas estructuradas con bordes estilizados, bloques de citas, texto enriquecido (negrita, cursiva, subrayado, tachado, colores RGB y resaltados).
  - Extracción e incrustación de imágenes del documento (`png`, `jpeg`, `gif`, `bmp`, `webp`) adaptadas al ancho de pantalla.
  - Compatibilidad de lectura con documentos binarios heredados de Microsoft Word 97-2003 (`.doc`) mediante extractor de texto OLE2.

### 🌓 Temas de Lectura Personalizados y Escalado de Texto
- **Modos Día, Noche y Sepia**:
  - Modo Día: fondo blanco con tipografía oscura clásica de alto contraste.
  - Modo Noche: fondo negro profundo OLED `#121212` con texto gris claro suave `#E0E0E0` para mínima fatiga ocular.
  - Modo Sepia: fondo cálido `#FBF0D9` con tipografía café `#5F4B32` emulando papel de libro.
- **Control de Tamaño de Letra (80% a 150%)**:
  - Ajuste fluido de escala tipográfica con preajustes rápidos (Compacto 85%, Normal 100%, Grande 120%, Enorme 140%) y persistencia en preferencias.

### 🔍 Búsqueda Interactiva, Exportación a PDF y Herramientas
- **Búsqueda en Tiempo Real con Conteo de Coincidencias**:
  - Barra superior de búsqueda con resaltado interactivo, navegación anterior/siguiente y contador de coincidencias en vivo (ej. «1 de 4»).
- **Exportación e Impresión a PDF**:
  - Integración nativa con el servicio de impresión de Android (`PrintManager`) para exportar o imprimir documentos directamente a PDF.
- **Copia de Texto y Ficha de Propiedades**:
  - Acceso directo para copiar todo el contenido al portapapeles y diálogo con estadísticas del documento (palabras, caracteres, párrafos, tablas e imágenes).

---

# OpenManager v1.9.64: Visor Nativo de Archivos PDF con Zoom Vectorial, Temas de Lectura y Navegación Rápida

### 📑 Renderizado Vectorial de Alta Calidad y Gestos Multitáctil
- **Motor Basado en `PdfRenderer`**:
  - Renderizado nítido a resolución nativa de cada página con eliminación de pixelación.
  - Zoom fluido de 1.0x a 5.0x mediante gestos táctiles de pellizco (`ScaleGestureDetector`) y doble toque.
- **Modos de Visualización Día, Noche y Sepia**:
  - Inversión cromática de alta fidelidad para documentos PDF en modo Noche y Sepia.
- **Navegación Rápida y Salto a Página**:
  - Diálogo de salto numérico directo a cualquier página («Ir a página X de N»).
  - Desplazamiento vertical continuo y modo inmersivo a pantalla completa.
  - Impresión y exportación nativa a través del framework de impresión del sistema.

---

# OpenManager v1.9.63: Blindaje de Seguridad Deadman para Particiones Críticas y Resiliencia de Insets

### 🛡️ Protección de Particiones y Detección de Bloques Críticos
- **Salvaguardas para `/dev/block` y Particiones de Arranque**:
  - Prevención de modificaciones accidentales en particiones vitales del dispositivo (`boot`, `recovery`, `system`, `vendor`, `super`, etc.).
  - Inspección segura de cabeceras de partición y bypass de bloqueos SELinux.
- **Resiliencia de Insets de Teclado**:
  - Adaptación fluida ante apertura y cierre de teclado virtual en Android 10 a 15 sin parpadeos ni solapamientos.

---

# OpenManager v1.9.62: Extracción y Volcado Seguro de Particiones a Archivos .img

### 💾 Extracción Directa de Particiones a Almacenamiento
- **Operaciones de Superusuario en `/dev/block/by-name`**:
  - Corrección de `AccessDeniedException` al copiar bloques de particiones protegidas (como `boot_b`, `boot_a`, `init_boot`).
  - Enrutamiento por comandos elevados de superusuario (`su dd / cat`) para volcar particiones directamente a archivos `.img` en `/sdcard` o tarjetas SD externas.
  - Verificación previa de espacio libre disponible antes de iniciar la extracción.

---

# OpenManager v1.9.61: Refinamiento de Botones y Diseño del Diálogo de Actualización

### 🎨 Corrección de Espaciado y Botones en Pantallas Angostas
- Eliminado el problema donde el botón de actualización se comprimía verticalmente mostrando letras apiladas.
- Calibración de márgenes, padding y peso tipográfico en diálogos de actualización.

---

# OpenManager v1.9.60: Corrección de Insets de Barra Superior y Rediseño de Acciones

### 📱 Optimización de Barra de Estado y Header Dual-Panel
- Adaptación precisa al área segura de la barra de estado y cámara frontal (notch / cutout) en modo de panel doble.
- Organización jerárquica de botones de acción en actualizaciones.

---

# OpenManager v1.9.59: Optimización de Rendimiento de Inicio y Ajustes de Detalles

### ⚡ Corrección de Retardos de Apertura y Formateo
- Reducción del retardo inicial al listar carpetas voluminosas.
- Formato limpio y sin truncamiento en el texto del encabezado MT Manager y tamaños de disco.

---

# OpenManager v1.9.58: Control en Ajustes para Mover a la Papelera al Eliminar (OFF por Defecto) y Ocultamiento de la Barra Lateral

### 🗑️ Supresión de la Papelera al Borrar por Defecto
- **Eliminación Directa y Limpia sin Avisos de Papelera**:
  - Se solucionó el comportamiento por el cual al borrar archivos se preguntaba si se deseaban mover a la papelera de reciclaje.
  - Se añadió la opción **«Mover a la papelera al eliminar archivos»** en Ajustes (`Ajustes > 4. Papelera de Reciclaje`), la cual viene **desactivada por defecto (OFF)**.
  - Al estar desactivada (estado predeterminado), el diálogo de eliminación muestra una confirmación directa y limpia (`¿Eliminar “archivo”?` o `¿Eliminar X archivos?`) sin casillas, avisos ni menciones de papelera de reciclaje, borrando los archivos directamente.

### 🚫 Ocultamiento Completo de la Papelera en la Barra Lateral
- **No Aparece a Menos que se Active en Ajustes**:
  - La herramienta `4. Papelera de Reciclaje` en el menú lateral (drawer) ahora se oculta de forma automática (`View.GONE`) cuando la opción está desactivada en Ajustes.
  - No aparece en la barra lateral ni molesta al usuario a menos que éste decida activarla explícitamente desde Ajustes.

### ⚙️ Habilitación Manual y Sub-Opciones Dependientes
- **Control Total para el Usuario**:
  - Únicamente si el usuario entra a `Ajustes > 4. Papelera de Reciclaje` y activa manualmente el interruptor:
    1. Se hace visible el elemento `Papelera de Reciclaje` en la barra lateral con navegación a su directorio protegido.
    2. En el diálogo de eliminación aparece la casilla `[ ] Mover a la papelera de reciclaje`.
    3. Se habilitan las opciones dependientes: marcar por defecto y auto-limpieza programada (a los 7 o 30 días).

---

# OpenManager v1.9.57: Atribución Completa de Autoría a Uamo11, Sitio Web uam.lol y Sección Dedicada de Agradecimientos a Hai Zhang (Shangai)

### 👤 Autoría y Desarrollo Exclusivo de OpenManager: Uamo11
- **Atribución Clara y Precisa del Creador**:
  - Se actualizó toda la información de autoría en la aplicación para dejar perfectamente claro que el único autor y desarrollador de OpenManager es **Uamo11**.
  - Enlace directo al sitio web personal del autor: [uam.lol](https://uam.lol), acompañado de un nuevo icono vectorial de globo terráqueo/web de Material Design.
  - Enlace directo al perfil de GitHub del desarrollador: [github.com/uamo11](https://github.com/uamo11).
  - Actualización exhaustiva en los 34 idiomas soportados por la aplicación (`res/values-*/strings.xml`).

### 🤝 Sección Dedicada de Agradecimientos y Proyecto Base (Hai Zhang / Shangai)
- **Reconocimiento Honesto al Proyecto Base**:
  - Incorporada una sección especial titulada *"Agradecimientos y Proyecto Base"* que acredita formalmente a **Hai Zhang (Shangai)** como autor del proyecto base original Material Files.
  - Se explica claramente que OpenManager toma como base el trabajo de Hai Zhang con profundas modificaciones y añadidos (gestor root MT Manager, compatibilidad libarchive, terminal, editor de texto, backup en la nube, APK tools, etc.).
  - Enlaces directos al repositorio original de Material Files (`github.com/zhanghai/MaterialFiles`) y al perfil de Hai Zhang (`github.com/zhanghai`).

### 📱 Rediseño Modular de la Pantalla «Acerca de OpenManager» en Material Cards
- **Estructura Visual Elegante y Limpia**:
  - **Tarjeta 1 (OpenManager)**: Nombre de la app, icono, versión actual, repositorio oficial (`github.com/uamo11/OpenManager`), licencias de código abierto (GPLv3) y política de privacidad.
  - **Tarjeta 2 (Autor de OpenManager)**: Ficha de Uamo11 como único creador de OpenManager con accesos directos a su web (`uam.lol`) y GitHub (`uamo11`).
  - **Tarjeta 3 (Agradecimientos y Proyecto Base)**: Ficha de agradecimientos a Hai Zhang (Shangai) y enlace al repositorio base.
- **Navegación Inteligente desde Ajustes**:
  - Al pulsar la opción *"Agradecimientos"* en el menú de Ajustes, la aplicación abre automáticamente la pantalla y realiza un desplazamiento fluido (`smoothScrollTo`) directamente hasta la tarjeta de Agradecimientos y Proyecto Base.

---

# OpenManager v1.9.56: Detección Dinámica de Root en Caliente (Sin Salir de la App), Corrección Integral de Iconos y Soporte Robusto para DFRoot y Gestores

### 🚀 Detección Dinámica de Superusuario en Caliente (Sin Reiniciar la App)
- **Eliminada la Necesidad de Salir de la App tras Conceder Permisos Root**:
  - Se corrigió el problema por el cual al conceder permisos root (en Magisk, KernelSU, APatch, DFRoot, etc.), era necesario forzar el cierre y volver a abrir la aplicación para que reconociera el acceso root.
  - Implementado sistema de invalidación dinámica de caché (`SuperuserDetector.invalidateCache()`) y reactivación en `FileListActivity.onResume()`.
  - Al regresar a OpenManager tras conceder permisos en el diálogo o app de root, se re-evalúan los privilegios en segundo plano automáticamente, actualizando el estado, estadísticas del drawer y recargando el directorio raíz si estaba abierto con error de permisos.
- **Re-detección Instantánea al Pulsar la Tarjeta en Ajustes**:
  - Al tocar la tarjeta de superusuario en `Ajustes`, se realiza una comprobación forzada en caliente (`detect(forceRefresh = true)`), actualizando el diálogo de detalles al segundo con el estado real.

### 🎨 Corrección Integral de Renderizado y Calidad de Iconos de Root
- **Eliminación del Tintado Gris Parásito (`app:tint`)**:
  - Se corrigió la regla XML en la tarjeta de estado donde `app:tint="#B0BEC5"` teñía de gris todos los iconos de superusuario (KernelSU, Magisk, APatch, DFRoot, Shizuku), destruyendo sus colores originales y contraste.
  - Se configuró la limpieza completa de tintes (`imageTintList = null` y `clearColorFilter()`) en modo activo para que cada icono luzca con sus colores e identidad originales.
- **Aislamiento de Fondos y Transparencias Alpha**:
  - Se eliminaron los fondos sólidos cuadrados (marrones, blancos y fucsias) que causaban bordes toscos en KernelSU, Magisk Delta y APatch dentro del contenedor circular.
  - Se procesaron e integraron versiones con transparencia alfa limpia en `drawable/` y `drawable-nodpi/` para máxima nitidez en pantallas de cualquier densidad (xxhdpi, xxxhdpi).
- **Corrección de Duplicidad de Iconos y Encabezados en DFRoot**:
  - Corregido el bug donde el logo de DFRoot se mostraba duplicado (icono principal + mini icono) y el encabezado repetía `"DFRoot (Jailbreak) + DFRoot"`. Ahora se muestra de forma limpia y elegante.

### 🛡️ Detección Robusta de DFRoot (DirtyFlag Exploit) y Gestores de Kernel
- **Ampliación Exhaustiva de Firmas para DFRoot**:
  - Reconocimiento de nuevas rutas de binarios y scripts de elevación: `/data/local/tmp/dfroot`, `/data/local/tmp/dirtyflag`, `/data/local/tmp/dfroot.sh`, `/data/local/tmp/dirty_flag.sh`, `/data/local/tmp/dfsu`, `/data/local/tmp/rootshell`, `/system/bin/dfroot`.
  - Reconocimiento de propiedades de sistema: `ro.boot.dirtyflag`, `ro.dfroot`, `sys.dfroot`, `persist.dfroot`, `ro.dirtyflag`, `dfroot.version`.
  - Detección de nuevos paquetes del gestor DFRoot / DirtyFlag.
  - Preservación del tipo `DFROOT` con su icono nativo tras la concesión de privilegios root (evitando degradación a genérico).

---

# OpenManager v1.9.55: Elevación Automática de la Barra Inferior del Editor de Texto sobre el Teclado Virtual (Paridad MT Manager)

### ⌨️ Elevación y Sincronización de la Barra de Herramientas y Símbolos con el Teclado
- **Barra de Símbolos sobre el Teclado Virtual (`WindowInsetsCompat.Type.ime()`)**:
  - Se corrigió el problema por el cual la barra inferior de símbolos y navegación (`[◀] [▶] [▲] [▼] [→|] [|←] [TAB] [↶] [↷] [🔍]`) quedaba oculta detrás del teclado al editar archivos en Android 10, 11, 12, 13, 14 y 15.
  - Ahora, al abrir el teclado virtual de Android (IME), la barra inferior sube automáticamente y se posiciona directamente encima del teclado, exactamente igual que en MT Manager.
  - Al cerrar o descartar el teclado, la barra regresa suavemente al borde inferior de la pantalla, adaptándose a la barra de navegación o barra de gestos del sistema.
- **Animación Fluida Sincronizada con el Teclado (`WindowInsetsAnimationCompat`)**:
  - Implementado callback de animación en tiempo real que desliza la barra hacia arriba y hacia abajo acompañando el movimiento del teclado a 60/120 Hz sin saltos visuales.
- **Auto-Ajuste del Área de Edición y Auto-Scroll del Cursor**:
  - El espacio de trabajo del editor se redimensiona reactivamente para mantenerse visible entre la barra superior y la barra de símbolos.
  - Si la posición actual del cursor queda debajo del área visible al desplegarse el teclado, el editor realiza automáticamente un desplazamiento suave (`smoothScrollTo`) para mantener la línea activa a la vista del usuario.
- **Transición Edge-to-Edge en `TextEditorActivity`**:
  - Habilitada la gestión avanzada de ventanas mediante `WindowCompat.setDecorFitsSystemWindows(window, false)` garantizando entrega precisa de eventos de teclado en todos los fabricantes (MIUI, HyperOS, OneUI, Pixel OS, etc.).
- **Suite de Pruebas Unitarias Automatizadas**:
  - Nueva suite `TextEditorKeyboardInsetsTest.kt` validando el cálculo de márgenes, restauración tras descartar teclado y compatibilidad con particularidades de fabricantes OEM.

---

# OpenManager v1.9.54: Rediseño de la Barra Inferior de Selección con Iconos MT Manager y Botón de Cancelación [✕]

### 🎯 Rediseño Estético y Funcional de la Barra de Selección (Paridad MT Manager)
- **Sustitución de Texto Simple por Barra de Iconos Estilizada**:
  - Se sustituyeron los textos planos (`Todo (1)`, `Copiar >>`, `Mover >>`, `Borrar`, `Más...`) por una barra inferior idéntica en diseño y dimensiones a la barra de estado normal (`bottomBarNormal`).
  - Cada acción es ahora un `ImageButton` con efecto ripple sin bordes (`?selectableItemBackgroundBorderless`), tintado blanco nítido y distribución simétrica de 5 columnas.
- **Botón de Cancelación de Selección [✕]**:
  - El primer botón ahora muestra el icono de cierre `[✕]`.
  - **Pulsación corta**: Desmarca todos los elementos y cierra el modo de selección al instante (`activeFragment.clearSelectedFiles()`).
  - **Pulsación larga**: Atajo para seleccionar todos los archivos (`activeFragment.selectAllFiles()`) con aviso toast.
- **Iconos Direccionales e Inteligentes para Copiar y Mover**:
  - **Copiar / Extraer**: Muestra el icono de duplicación/copia o el icono de extracción de caja con flecha (`extract_icon_white_24dp`) cuando se navega dentro de archivos comprimidos.
  - **Mover Direccional**: Muestra la carpeta con flecha apuntando a la derecha (`move_icon_white_24dp`) al estar en el panel izquierdo (A), o apuntando a la izquierda (`move_left_icon_white_24dp`) al estar en el panel derecho (B).
  - Atenuación y deshabilitación reactiva (`alpha = 0.35f`) cuando la operación de mover no es permitida (rutas de sólo lectura o archivos comprimidos).
- **Iconos de Borrado y Menú Contextual con Tooltips**:
  - Icono de papelera para eliminación rápida y 3 puntos verticales (`⋮`) para el menú desplegable.
  - Soporte completo de tooltips nativos (`TooltipCompat.setTooltipText`) al mantener pulsado cualquier icono.
  - Incorporada la opción `"Seleccionar todo"` en el menú desplegable de más opciones (`showMoreSelectionMenu`).
- **Pruebas Unitarias**:
  - Suite `DirectionalActionLogicTest.kt` ampliada para validar la resolución dinámica de iconos según el panel y el tipo de origen.

---

# OpenManager v1.9.53: Sincronización Automática y Detección de Cambios Externos en el Editor de Texto (Paridad MT Manager)

### 🔄 Detección Inteligente de Cambios Externos en el Editor de Texto
- **Aviso en Tiempo Real cuando un Archivo es Modificado Externamente**:
  - Exactamente como en MT Manager, cuando un archivo abierto en el Editor de Texto es modificado en segundo plano en disco (por scripts de consola/terminal, compiladores, comandos Git, descargas o aplicaciones externas), OpenManager detecta el cambio automáticamente y despliega un diálogo de confirmación:
    - **Título**: `"Archivo modificado externamente"`
    - **Opciones claras**: `"Sincronizar"` y `"Conservar mis cambios"` (o `"Cancelar"` si no hay cambios pendientes).
- **Protección de Cambios Locales sin Guardar**:
  - Si el usuario tiene ediciones sin guardar en el editor, el diálogo advierte explícitamente:
    `"El archivo ha sido modificado externamente y tienes cambios locales sin guardar en el editor.\n\nSi sincronizas, se perderán tus modificaciones actuales.\n\n¿Deseas sincronizar de todas formas o conservar tus cambios?"`
  - Evita la pérdida accidental de trabajo en curso.
- **Sincronización Limpia y Preservación de Estado**:
  - Al pulsar `"Sincronizar"`:
    - Se recarga el contenido fresco desde el disco.
    - Se preserva de forma transparente la posición del cursor de texto y el desplazamiento de scroll (`scrollY`), evitando desorientación visual.
    - Se notifica mediante Toast: `"Archivo sincronizado exitosamente"`.
  - Al pulsar `"Conservar mis cambios"` o descartar el diálogo:
    - Se actualiza la marca de tiempo conocida (`acknowledgeExternalChange`), evitando que el cuadro de diálogo vuelva a aparecer de manera molesta mientras el usuario continúa redactando.
- **Doble Mecanismo de Verificación (Al Reanudar y en Segundo Plano)**:
  - Verificación inmediata en `onResume()` al regresar de otra aplicación o pestaña.
  - Observador periódico (`startFileChangeWatcher`) cada 2.5 segundos mientras la pantalla está activa, con cancelación automática en `onPause()` y `onDestroyView()` para garantizar cero impacto en la batería.
- **Supresión de Falsos Positivos durante el Autoguardado (`isSelfSaving`)**:
  - Cuando el usuario pulsa Guardar o la app guarda el archivo, la bandera `isSelfSaving` ignora temporalmente la actualización del timestamp en disco generada por la propia aplicación, actualizando atómicamente los metadatos internos de carga.
- **Suite de Pruebas Unitarias Automatizadas**:
  - `TextEditorFileSynchronizationTest.kt` validando detección de timestamp, variaciones de tamaño, supresión en autoguardado, persistencia tras descartar diálogo y selección adaptativa de textos de confirmación.

---

# OpenManager v1.9.52: Corrección y Blindaje de Archivos Script (.sh) y Binarios dentro de Archivos Comprimidos (Paridad MT Manager)

### 🛡️ Corrección Crítica de Crash al Pulsar Archivos de Script (.sh, .bash, .zsh, etc.) dentro de Archivos Comprimidos
- **Apertura Directa en Editor de Texto (Paridad MT Manager)**:
  - Al explorar dentro de archivos comprimidos (ZIP, APK, TAR, etc.) y pulsar sobre cualquier archivo `.sh`, `.bash`, `.zsh`, `.py`, `.lua`, etc., la aplicación ahora lo abre de inmediato en el Editor de Texto (`TextEditorActivity`), exactamente como lo hace MT Manager.
  - Se eliminó el intento erróneo de enrutar rutas virtuales dentro de archivos hacia el ejecutor de scripts del sistema (`ScriptRunnerHelper.showScriptActionDialog`), el cual causaba caídas al intentar resolver permisos POSIX o invocar streams nativos concurrentes sobre entradas de archivo virtuales no extraídas.
- **Blindaje Total de `ScriptRunnerHelper`**:
  - `isExecutableOrScript(file: FileItem)` y `isExecutableOrScript(path: Path)` retornan estrictamente `false` si la ruta pertenece a un archivo comprimido (`path.isArchivePath == true`).
  - Safe-calls con respaldo ante nombres de archivo nulos (`path.fileName?.toString() ?: ""`) previniendo `NullPointerException`.
  - En `showScriptActionDialogInternal`: Se agregó una guarda inicial que redirige inmediatamente a `TextEditorActivity` si la ruta es un `ArchivePath`, además de envolver toda la inicialización de la interfaz en bloques defensivos `try-catch` con respaldo seguro.
  - En `executeScriptOrBinary`: Se añadió comprobación que advierte amigablemente si se intenta ejecutar directamente un script virtual sin extraerlo primero.
- **Protección de Permisos en Archivos Comprimidos (`MtPermissionsHelper`)**:
  - `MtPermissionsHelper.getPermissions` detecta `path.isArchivePath` y genera información de permisos de sólo lectura simulada (660/755) sin intentar llamar a `Os.lstat` sobre rutas locales ficticias.
  - `showPermissionsDialog` y `applyPermissions` rechazan modificaciones sobre archivos comprimidos informando al usuario que son de sólo lectura.
- **Ampliación de Formatos de Texto y Código en `FileListFragment`**:
  - Se expandió la lista de tipos editables reconocidos directamente para abarcar todos los scripts y lenguajes comunes (`sh`, `bash`, `zsh`, `py`, `lua`, `js`, `ts`, `sql`, `gradle`, `rs`, `go`, etc.) para abrir sin bloqueos ni lecturas síncronas innecesarias en el hilo principal.
- **Suite de Pruebas Unitarias**:
  - Nueva suite `ScriptArchiveHandlingTest.kt` validando la clasificación de documentos no ejecutables, la auditoría segura de scripts y la simulación del enrutamiento de scripts virtuales hacia el editor de texto.

---

# OpenManager v1.9.51: Sistema Inteligente de Actualizaciones In-App, Detección de Canal (Debug / Estable) y Descarga Directa

### 🔄 Sistema de Actualizaciones Integrado y Verificación Automática
- **Interruptor de Verificación Automática en Ajustes (Desactivado por Defecto)**:
  - En la sección **10. Información del Sistema y Registro** de Ajustes, se incorporó la opción `"Buscar actualizaciones automáticamente"` (`key_auto_check_updates`), configurada como **desactivada (`false`) por defecto** según los requerimientos.
  - Al estar activada, la aplicación comprueba en segundo plano al iniciar (`FileListActivity.onCreate`) si existe una versión más reciente en GitHub Releases. Si hay una nueva versión disponible, despliega una ventana emergente informativa con las novedades y el enlace de actualización. Si no hay actualizaciones o no hay conexión, se mantiene en silencio sin interrumpir al usuario.
- **Comprobación Manual con Diálogos Informativos**:
  - Al pulsar `"Buscar actualizaciones"` en Ajustes:
    - Muestra un diálogo de progreso modal: `"Comprobando versiones disponibles en GitHub…"`.
    - Si el usuario ya cuenta con la versión más reciente: Despliega el diálogo `"OpenManager está al día"` informando que se posee la última versión disponible (`v1.9.51`) y mostrando el canal actual del dispositivo.
    - Si se produce un error de red o timeout: Informa amigablemente con opción de `"Reintentar"`.
    - Si existe una actualización: Abre la ventana de actualización completa con las mejoras y opciones de descarga.

### 📱 Detección Inteligente de Canal (Debug vs Release / Estable)
- **Selección Precisa del APK Adecuado para el Celular**:
  - `UpdateChecker` inspecciona el entorno del dispositivo mediante `BuildConfig.DEBUG` y banderas de desarrollo (`ApplicationInfo.FLAG_DEBUGGABLE`).
  - **Canal Debug**: Asigna y descarga automáticamente `OpenManager-vX.Y.Z-debug.apk` con distintivo visual en azul `[Canal: Debug (Desarrollo)]`.
  - **Canal Release / Estable**: Asigna y descarga automáticamente `OpenManager-vX.Y.Z-release.apk` con distintivo visual en verde `[Canal: Release (Estable)]`.
  - Evita inconsistencias de firma o errores de paquete cruzados entre versiones de depuración y producción.

### 📥 Descarga en Tiempo Real e Instalación Directa
- **Diálogo de Descarga con Métricas**:
  - Progreso visual mediante `LinearProgressIndicator` horizontal (`0% - 100%`).
  - Muestra bytes descargados contra el total (`12.5 MB / 34.9 MB (35%)`) y velocidad de transferencia en tiempo real (`3.2 MB/s`).
  - Soporta redirecciones HTTP (301, 302, 307, 308) hacia el almacenamiento de GitHub/Amazon S3.
  - Opción de cancelación limpia eliminando fragmentos temporales (`.apk.tmp`).
  - Guarda los archivos en `/storage/emulated/0/OpenManager/updates/` (o caché interno si el almacenamiento externo no está disponible).
- **Instalación Integrada y Multimétodo**:
  - Al concluir la descarga, inicia automáticamente el instalador:
    - Si el usuario tiene activo Root y privilegios concedidos: Instala silenciosamente vía `pm install` con `ApkInstallHelper.installApkWithRoot`.
    - Si el usuario tiene activo Shizuku y el servicio enlazado: Instala vía `ApkInstallHelper.installApkWithShizuku`.
    - Por defecto o respaldo: Lanza el instalador estándar de Android mediante `FileProvider` (`ACTION_VIEW`, `application/vnd.android.package-archive`, `FLAG_GRANT_READ_URI_PERMISSION`).

### 🧪 Pruebas Unitarias Automatizadas
- Nueva suite `UpdateCheckerLogicTest.kt` validando:
  - Comparación de versiones semánticas (`isVersionNewer`).
  - Selección de APK según el canal (Debug vs Release) y fallback ante APK único.
  - Parseo de respuestas JSON de la API de GitHub Releases.
  - Formateo de bytes y unidades (`B`, `KB`, `MB`, `GB`).
  - Validación de que la comprobación automática está desactivada por defecto (`default == false`).

---

# OpenManager v1.9.50: Integración Completa de la Papelera de Reciclaje, Estado Predeterminado Desactivado y Limpieza Segura

### 🗑️ Integración de la Papelera de Reciclaje en el Menú Lateral y Ajustes
- **Título Limpio en el Menú Lateral ("Papelera de Reciclaje")**:
  - Se eliminó el prefijo numérico `"4. "` en el menú lateral ("Herramientas"), mostrando `"Papelera de Reciclaje"` (en español) / `"Recycle Bin"` (en inglés) de manera limpia y consistente.
- **Estado Inicial Desactivado por Defecto ("Que vendrá off")**:
  - La preferencia `key_enable_recycle_bin` viene configurada en `false` por defecto, respetando la configuración inicial solicitada.
- **Acceso Inteligente desde el Menú Lateral**:
  - Al pulsar sobre `"Papelera de Reciclaje"` en la barra de herramientas lateral:
    - Si está **activa en ajustes**: Navega de inmediato a la carpeta de la papelera (`/storage/emulated/0/OpenManager/.recycle`), asegurando la creación del directorio y el archivo `.nomedia` para que los archivos borrados no aparezcan en la galería multimedia de Android.
    - Si está **desactivada en ajustes**: Muestra un diálogo informativo que permite activarla y abrirla con un solo toque, o ingresar a los Ajustes.
- **Eliminación Definitiva y Prevención de Bucles**:
  - Al eliminar elementos situados dentro de la papelera (`isInsideRecycleBin`), el diálogo cambia automáticamente a `"Eliminar definitivamente"` y ejecuta un borrado permanente e irreversible (`FileJobService.delete`), evitando reubicar archivos sobre sí mismos.
  - Al eliminar elementos fuera de la papelera con la función activa, se presenta la casilla de verificación `[✓] Mover a la papelera de reciclaje`.
- **Acción "Vaciar papelera de reciclaje"**:
  - Se añadió la opción `"Vaciar papelera de reciclaje"` en el menú contextual de 3 puntos (`mt_overflow_menu`), visible únicamente cuando el usuario se encuentra dentro del directorio de la papelera.
- **Limpieza Automática Programada y Pruebas Unitarias**:
  - Ejecución en segundo plano de limpieza de archivos expirados (según el intervalo configurado: nunca, 7 días o 30 días), preservando `.nomedia`.
  - Cobertura completa de pruebas unitarias en `RecycleBinLogicTest.kt`.

### 🗜️ Corrección Definitiva de Exploración de ZIPs en Tarjeta SD y Desintoxicación de Error Xar
- **Eliminación del Formato XAR en `ArchiveSecurityManager`**:
  - Al registrar formatos en libarchive, el formato XAR (no compilado en Android por falta de libxml2) emitía `ARCHIVE_WARN` y envenenaba el búfer de error interno con `"Xar not supported on this platform"`. Cualquier fallo posterior reportaba este mensaje engañoso.
  - Se retiró la llamada a `readSupportFormatXar`, evitando la contaminación del búfer de error nativo.
- **Prevención de Falsos Fin de Archivo (EOF) en Callbacks de Lectura (`ReadArchive.kt`)**:
  - Cuando los callbacks de lectura sobre canales o streams leían 0 bytes transitorios, devolvían un búfer con `remaining() == 0`, lo que libarchive interpretaba como EOF prematuro.
  - Los callbacks ahora leen en bucle hasta obtener al menos 1 byte o `-1` (EOF real).
- **Motor de Respaldo Resiliente con `ZipFile` y `ZipInputStream` de Android**:
  - Si libarchive experimenta problemas de seek o compatibilidad al leer archivos en tarjetas MicroSD o USB, el sistema conmuta automáticamente al motor nativo de Android (`java.util.zip.ZipFile` / `ZipInputStream`), permitiendo explorar archivos ZIP, ROMs, APKs y extraer sus contenidos sin fallo alguno.
- **Corrección de Referencia en Diálogo de Ajustes (`FileListActivity.kt`)**:
  - Se corrigió la referencia `R.string.settings` por `R.string.settings_title`.

---

# OpenManager v1.9.49: Corrección de Exploración de Archivos ZIP/ROM en Tarjeta SD y Aislamiento de Raíz Virtual

### 🗜️ Corrección de Exploración de ZIPs y ROMs desde Tarjeta SD / Almacenamiento Externo
- **Aislamiento de Claves de Caché en `DirectorySnapshotCache`**:
  - Se corrigió la colisión de claves en la caché en memoria LRU (`DirectorySnapshotCache`), donde la ruta raíz interna de cualquier archivo comprimido (`path.toString() == "/"`) compartía la misma clave que el directorio raíz de Linux (`"/"`).
  - Al abrir un archivo ZIP, ROM o APK, la caché devolvía inmediatamente el listado almacenado de `/` (carpetas de sistema `/root`: `acct`, `apex`, `bin`, `data`, etc.) antes o durante la carga del archivo.
  - La clave de caché ahora utiliza el URI completo y único (`path.toUri().toString()`), garantizando independencia absoluta entre el sistema de archivos raíz (`file:///`) y cada archivo comprimido (`archive:////.../archivo.zip?/`).
- **Blindaje Estricto de `UnprivilegedDirectoryResolver`**:
  - Se añadió validación obligatoria al inicio de `UnprivilegedDirectoryResolver.resolveEntriesForPath`: si la ruta corresponde a un archivo comprimido (`isArchivePath`) o no es una ruta Linux (`!isLinuxPath`), devuelve inmediatamente una lista vacía.
  - En `FileListLiveData`, se eliminó cualquier llamada de contingencia a `UnprivilegedDirectoryResolver` o a `java.io.File("/")` cuando la ruta cargada es un `ArchivePath`.
  - Si un archivo comprimido no puede cargarse o está protegido con contraseña, se propaga el error limpio o el diálogo de contraseña en lugar de mostrar falsamente el árbol de carpetas de `/root`.
- **Modo Fallback Resiliente en `ArchiveReader` para ZIPs Grandes y ROMs con Firma OTA**:
  - Al abrir archivos ZIP complejos, paquetes de ROMs de Android (LineageOS, Xiaomi.eu, PixelExperience, etc.) con bloques de firma digital de recovery/OTA al final del archivo central, o canales de almacenamiento secundario con errores de seek, `ArchiveReader.openArchive` ahora captura cualquier excepción en `ReadArchive(channel)` y conmuta fluidamente a lectura secuencial vía `InputStream` desde el byte 0.
  - En `ArchiveReader.readEntries`, si la lectura de entradas falla a través del canal seekable, se realiza un segundo intento automático mediante streaming secuencial antes de fallar.
  - En `ReadArchive.kt`, los callbacks de seek, skip y read protegen contra desplazamientos negativos (`newPosition < 0`) y encapsulan excepciones de canal NIO (`IllegalArgumentException`, etc.) previniendo fugas no controladas a través de la interfaz JNI de libarchive.

---

# OpenManager v1.9.48: Botón de Atrás al Ver APKs y Rediseño Anti-Desbordamiento en Menú de APK con Icono de Lápiz

### 🔙 Botón de Retroceso y Navegación al Explorar APKs
- **Corrección de `isHomeOrRootPath` para Rutas de Archivos Comprimidos (`ArchivePath`)**:
  - Al explorar el interior de un archivo APK o comprimido mediante la acción "VER", la ruta raíz interna (`/`) se clasificaba erróneamente como la raíz del sistema o directorio home.
  - Esto provocaba que `canNavigateUp` devolviese `false`, ocultando el botón dedicado de retroceso `←` (`btnMainBack`) en la barra superior y desactivando los callbacks de retorno (`navigateUpCallback`).
  - Con la nueva verificación (`if (path.isArchivePath) return false`), el botón `←` permanece visible en la barra superior y tanto el botón superior, como el botón inferior `<` y el gesto de retroceso del sistema permiten regresar de forma limpia a la carpeta contenedora (`/storage/emulated/0`).
  - Se garantiza además la presencia del elemento `[📁↑] ..` como primer elemento en la lista de archivos del APK.

### 📱 Rediseño Anti-Desbordamiento del Menú APK y Botón Ver con Lápiz
- **Alineación Responsiva y Soporte Multi-Resolución (`dialog_mt_apk_info.xml`)**:
  - Encapsulado de la botonera inferior dentro de un contenedor `HorizontalScrollView` con `fillViewport="true"`, permitiendo que en resoluciones compactas o con fuentes ampliadas los botones nunca se corten contra el borde derecho ("traspasen la pared").
  - Optimización del padding del diálogo (`paddingStart/End="16dp"`) y márgenes entre botones para garantizar que en cualquier pantalla estándar de smartphone quepan las 4 acciones principales en una sola línea sin desbordar.
- **Icono de Lápiz en el Botón "VER" (`ic_pencil_edit_16dp.xml`)**:
  - Incorporación del vector de edición/lápiz Material en el botón de visualización (`btnApkView`) con tinte azul acorde a la acción (`#2196F3`), aportando una referencia visual clara de inspección y edición del APK.

---

# OpenManager v1.9.47: Buscador de Duplicados MT, Reemplazador de Palabras por Lotes y Fix de Barra Inferior con Teclado

### 🔍 Buscador de Archivos Duplicados MT
- **Motor de Escaneo en 3 Fases (`DuplicateFinderEngine.kt`)**:
  - Detección ultrarrápida:
    1. Agrupamiento inicial por tamaño (descarta archivos únicos sin lecturas de disco innecesarias).
    2. Hash parcial rápido (primeros y últimos 4KB con SHA-256).
    3. Verificación exhaustiva con suma SHA-256 completa en búfer para garantizar identidad exacta.
  - Filtros flexibles: profundidad recursiva, tamaño mínimo (`Todos`, `> 1 KB`, `> 100 KB`, `> 1 MB`), y extensiones de archivo personalizadas.
- **Interfaz y Gestión de Duplicados (`DuplicateFinderDialog.kt`, `dialog_duplicate_finder.xml`)**:
  - Vista de resultados agrupada por coincidencias idénticas con cálculo en tiempo real de bytes extra desperdiciados.
  - Píldoras de selección inteligente: **"Conservar más antiguo"**, **"Conservar más nuevo"**, **"Invertir"**, y **"Desmarcar todo"**.
  - Eliminación segura con confirmación y liberación inmediata de espacio en disco.

### 📝 Buscador y Reemplazador de Palabras en Archivos
- **Motor de Búsqueda y Reemplazo de Alto Rendimiento (`FileTextSearchEngine.kt`)**:
  - Búsqueda recursiva o local en archivos de texto, con detección y protección contra archivos binarios (análisis de bytes nulos y límite de 20MB).
  - Opciones de coincidencia: distinción de mayúsculas/minúsculas, palabra completa (`\b...\b`), expresiones regulares (Regex).
  - Filtro por extensiones con chips rápidos (`Todos`, `.xml`, `.smali`, `.java, .kt`, `.json, .txt`).
- **Sustitución de Texto Flexible ("algunas o todas las palabras")**:
  - **Reemplazar en seleccionados ("algunas palabras")**: Reemplaza únicamente en los archivos marcados por el usuario.
  - **Reemplazar en todos ("todas las palabras")**: Aplica el reemplazo en todas las coincidencias encontradas.
  - Sustitución atómica y segura mediante `Matcher.quoteReplacement` (inmune a fallos con caracteres especiales como `$` o `\`).
- **Navegación Interactiva al Editor de Código**:
  - Al pulsar sobre cualquier coincidencia en los resultados, se abre de inmediato en `TextEditorActivity` posicionando el cursor y haciendo scroll a la línea exacta (`EXTRA_GOTO_LINE`).

### ⌨️ Corrección de Visibilidad de Barra Inferior con Teclado
- **Ajuste de `windowSoftInputMode` y Detección de Insets IME**:
  - Declaración explícita de `android:windowSoftInputMode="adjustResize"` en `AndroidManifest.xml` para `FileListActivity`.
  - Integración de escucha de insets `WindowInsetsCompat.Type.ime()` en `FileListActivity.kt`: al abrirse el teclado virtual, el margen inferior de la barra de navegación se anula dinámicamente a `0dp`, permitiendo que la barra inferior (`#bottomBar`) repose sobre el teclado sin ocultarse ni salirse de pantalla.
  - Sincronización en `TextEditorFragment.kt` para que la barra de símbolos (`symbolBar`) y el panel de búsqueda se mantengan anclados sobre el teclado sin espacios muertos.

---

# OpenManager v1.9.46: Rediseño Developer-Grade de Terminal, Keycaps Táctiles y Blindaje de Seguridad

### ⚡ Rediseño Integral de la Interfaz de Terminal (Developer-Grade)
- **Eliminación del Aspecto Improvisado / Generado por IA en la Barra Superior**:
  - Reestructuración de `activity_terminal.xml`: eliminación de los botones de texto planos (`A-`, `14sp`, `A+`) amontonados en la barra de herramientas.
  - La barra principal (`MaterialToolbar`) ahora se concentra de forma limpia en la identidad del proceso (`scriptName` o shell activo) con tipografía monoespaciada y acciones superiores dedicadas: Escudo de auditoría de scripts, Copia rápida de salida y Menú contextual de tres puntos.
- **Franja HUD Técnica y Breadcrumb de Sesión en Tiempo Real**:
  - Subcabecera técnica (`38dp`, fondo Obsidian `#161B22` con borde divisor sutil `#21262D`):
    - **Insignia de Sesión (`layoutSessionBadge`)**: Píldora redondeada con indicador LED en vivo (`●` verde esmeralda `#3FB950` en ejecución, rojo `#F85149` si finalizó) con etiquetas monoespaciadas: `ROOT (#)`, `TERMEX (bash)`, `SHELL (sh)`, `EXIT [código]`.
    - **Ruta de Trabajo / Breadcrumb (`tvTerminalBreadcrumb`)**: Icono de carpeta vectorial con ruta acortada inteligentemente (`~`, `[app]`, `/system/bin`) en tipografía monoespaciada `#8B949E`.
    - **Cápsula de Zoom Ergonómica (`layoutZoomPill`)**: Control táctil unificado `[ − ]  14sp  [ + ]` dentro de una cápsula oscura (`#161B22`, radio 14dp), manteniendo el 100% de compatibilidad con atajos táctiles, restablecimiento a 14sp y teclas físicas de volumen.
- **Keycaps Táctiles de Desarrollador en el Teclado Extra (`TerminalExtraKeysView.kt`)**:
  - **Fila 0 (Chips de sintaxis y señales)**: Píldoras con resaltado semántico de sintaxis:
    - `Ctrl+C`: Insignia carmesí (`#3D1B1E` / texto `#FF7B72`) para identificación inmediata de interrupción SIGINT.
    - `Ctrl+D`: Púrpura (`#2A1B38` / `#D2A8FF`) para señal EOF.
    - `Ctrl+Z`: Ámbar (`#332212` / `#FFA657`) para suspensión SIGTSTP.
    - `Clear`: Azul cian (`#122738` / `#79C0FF`) para limpieza de pantalla.
    - Comillas (`"`, `'`), variables (`$`, `~`), tuberías (`|`, `>`, `&`) y banderas (`/`, `-`, `*`) con colores syntax-highlighting.
  - **Filas 1 y 2 (Keycaps táctiles)**:
    - Teclas direccionales (`▲`, `◀`, `▼`, `▶`): Keycaps elevados en gris pizarra (`#282E38`), borde `#3E4756`, glifos `#F0F6FC` y repetición continua con vibración háptica.
    - Modificadores `Ctrl` y `Alt`: En reposo presentan texto `#58A6FF`; al activarse/enclavarse se iluminan en **azul eléctrico brillante (`#1F6FEB` con borde `#58A6FF` de 2dp y texto blanco)**, brindando certeza visual absoluta del estado enclavado.
    - Tecla de borrado `⌫`: Acento ámbar `#FFA657` con auto-repetición.
- **Insignia Flotante de Seguridad Dead Man (`layoutDeadManAlertBadge`)**:
  - Cápsula flotante con elevación (4dp), degradado carmesí profundo (`#4A161A` ➔ `#2C0C0E`), borde `#F85149` (1.5dp), icono de calavera luminosa y texto monoespaciado `DEAD MAN: BLOQUEADO`.
- **Encuadre de Pantalla del Monitor de Terminal y Paleta Obsidian Dark**:
  - Fondo del contenedor en Obsidian oscuro (`#0D1117`), barras del sistema integradas (`#161B22` y `#0F1217`), y margen sutil para encuadrar la pantalla como un auténtico monitor de consola sin tocar los bordes del dispositivo.
- **Diálogo de Preferencias Material 3 (`terminal_preferences_dialog.xml`)**:
  - Reorganizado en tarjetas temáticas (`bg_terminal_pref_card`): Entorno & Ruta, Pantalla & Tipografía, Sistema & Binarios, con divisores suaves e iconos vectoriales.
- **Suite de Pruebas Unitarias de Terminal (`TerminalLogicTest.kt`)**:
  - Validación de combinaciones `Ctrl` / `Alt` y formateo de rutas de breadcrumb en el HUD.

---

# OpenManager v1.9.45: Blindaje Integral de Seguridad, Remediación CVE y Protección Avanzada de Kernel

### 🛡️ Auditoría y Mitigación Integral de Seguridad y Vulnerabilidades CVE
- **#1 [ALTA] Hardening del Servidor FTP Integrado**:
  - Restricción del acceso anónimo desactivado por defecto (`anonymous_login = false`).
  - Si el usuario habilita el acceso anónimo, se fuerza modo estrictamente de solo lectura (`writable = false`), impidiendo sobreescritura, borrado o subida maliciosa de archivos en la red local.
  - Generación de contraseñas seguras de alta entropía con `SecureRandom` excluyendo caracteres visualmente ambiguos (0, O, 1, l, I).
- **#2 [CRÍTICA] Mitigación Definitiva de CVE-2024-52046 en Apache MINA (`mina-core:2.1.3`, CVSS 9.8)**:
  - Neutralización en tiempo de compilación mediante clases seguras sustitutas (`ObjectSerializationDecoder.java` y `ObjectSerializationInputStream.java`) que anulan los gadgets RCE por deserialización insegura lanzando `SecurityException`.
  - Reglas de optimización en `proguard-rules.pro` para depurar el paquete del binario final compilado sin romper compatibilidad con Android API < 24.
- **#3 [MEDIA] Seguridad de Red y Supresión de Tráfico en Texto Claro Global**:
  - Corrección del nombre del recurso `res/xml/network_security_config.xml` (eliminando typo `netework_`).
  - Eliminación de `usesCleartextTraffic="true"` global en `AndroidManifest.xml`.
  - Confinamiento de certificados de usuario (`user` CA) exclusivamente a compilaciones de depuración (`debug-overrides`).
- **#4 [BAJA] Acotamiento de Exenciones de Hidden APIs en Runtime JNI (`hiddenapi.c`)**:
  - Eliminación de las exenciones globales wildcard (`""` y `"L"`).
  - Definición de lista blanca estricta (`EXEMPTION_PREFIXES`) limitada a las 17 firmas DEX esenciales para las funciones de OpenManager, con manejo y limpieza de excepciones JNI.
- **#5 [ALTA] Mitigación de CVE-2026-15028 en `libarchive:1.1.7` (CVSS 8.6)**:
  - Sanitizador continuo con estado `ArchiveSecuritySanitizer.StreamSanitizer` en `ReadArchive.kt` para inspeccionar flujos de entrada en tiempo real y neutralizar secuencias malformadas de atributos extendidos `SUN.holesdata` en cabeceras PAX de archivos TAR.
- **#6 [ALTA] Mitigación de CVE-2026-14164 en `libarchive:1.1.7` (CVSS 7.8)**:
  - Desactivación por defecto del soporte de descompresión RAR5 en `ArchiveSecurityManager.kt`.
  - Diálogo interactivo de advertencia (`MaterialAlertDialogBuilder`) al intentar habilitar el formato en Ajustes.
  - Pre-validación estructural profunda en Kotlin (`validateRar5`) antes de invocar la biblioteca C nativa: verificación de número mágico de 8 bytes, validación de CRC32 de cabecera, comprobación de VINT y limitación estricta de tipos de bloque (`HEAD_MAIN` / `HEAD_CRYPT`).
- **#7 [ALTA] Mitigación de GHSA-hvp5-5x4f-33fq en `jadx-core:1.4.7` (CVSS 7.5)**:
  - Decompilación exclusivamente en memoria con `NoOpCodeCache` y omisión de extracción de recursos nativos (`isSkipResources = true`).
  - Sanitización estricta de nombres relativos de clases y archivos exportados (`sanitizeRelativeSourcePath`) y confinamiento de rutas canónicas (`canonicalPath.startsWith(...)`) para prevenir Path Traversal y Zip Slip.
- **#8 [ALTA] Blindaje contra Syscalls Destructivas, Evasión por Symlinks y Comandos Encadenados**:
  - Resolución canónica profunda con `File.canonicalPath` en `DeadManProtectionManager.kt` (`isProtectedFromModification`, `isCatastrophicSystemDeletion`, `isCriticalBootFile`) que impide saltos de seguridad mediante enlaces simbólicos o secuencias `..` dirigidas a `/system`, `/vendor`, `/dev/block/`, `/data/system/` o `/data/adb/`.
  - Desglose de comandos encadenados mediante `[;&|\n]+` en `DeadManProtectionManager.kt` y `ScriptRunnerHelper.kt` para auditar cada subcomando de forma independiente contra patrones destructivos (`rm -r -f`, comodines, alias `toybox rm`/`busybox rm`, `chroot`, `pivot_root`, `reboot`, `sys_reboot`).
  - Incorporación en `ElfInspector.kt` de símbolos sensibles para enlaces simbólicos (`symlink`, `symlinkat`, `readlink`, `readlinkat`) y aislamiento (`chroot`, `pivot_root`, `setns`, `unshare`, `sys_reboot`).
  - Monitoreo en tiempo real de `/proc/<pid>/cwd` en `SyscallReaderMonitor.kt` para detectar ejecuciones con directorio de trabajo en particiones protegidas.

---

# OpenManager v1.9.44: Ejecución Avanzada de Binarios C/C++ (ELF) y Telemetría de Syscalls en Vivo

### ⚙️ Ejecución Hardened de Scripts y Binarios Compilados en C/C++ (ELF)
- **Superación de Restricciones SELinux y `noexec` en Android Storage**:
  - `/storage/emulated/0` está montado con la bandera `noexec`, lo que bloquea la ejecución de binarios ELF (`execve: Permission denied`) incluso bajo superusuario.
  - **Modo Root**: El binario se copia automáticamente a `/data/local/tmp/<bin>`, se le asignan permisos `chmod 755` y se ejecuta directamente desde una partición sin restricciones de ejecución.
  - **Modo Termex**: El binario se despliega en el directorio ejecutable de Termex (`$PREFIX/tmp` o `$PREFIX/bin`) con permisos `chmod 755`, ejecutándose nativamente con soporte de bibliotecas compartidas de Termex.
  - **Modo Sin Root / Cargador Dinámico**: Detección y ejecución mediante el enlazador dinámico de Android (`/system/bin/linker64` o `/system/bin/linker`), permitiendo cargar binarios dinámicos nativamente.
- **Detección de Binarios PIE vs Non-PIE**:
  - Verificación del tipo ELF (`ET_DYN` vs `ET_EXEC`). Se advierte al usuario si un binario antiguo no es Position-Independent Executable (PIE), el cual es requerido por Android 5.0+.

---

### ⚡ Lectura en Vivo y Telemetría de Syscalls de Linux/Android
- **Monitor de Sondeo en Tiempo Real (`SyscallReaderMonitor`)**:
  - Monitoreo en segundo plano de `/proc/<pid>/syscall` y `/proc/<pid>/io` durante la ejecución activa de cualquier proceso.
  - Rastreo automático de hilos y subprocesos hijos descubiertos en `/proc/<pid>/task`.
- **Traductor de Llamadas al Sistema Multi-Arquitectura (`SyscallResolver`)**:
  - Traducción instantánea de números de syscall según la arquitectura del dispositivo (ARM64, ARM32, x86_64, x86).
  - Categorización precisa: `DELETION_FS`, `PROCESS_EXEC`, `SIGNALING`, `PRIVILEGE`, `DEBUG_PTRACE`, `NETWORK`, `SYSTEM_ADMIN`, `MEMORY`, `FILE_IO`.
  - Métrica de llamadas I/O en tiempo real: `syscr` (lecturas del sistema) y `syscw` (escrituras del sistema), junto con bytes leídos y escritos.

---

### 🛡️ Transparencia Total y Detección de Syscalls de Riesgo
- **Inspector Estático de Binarios ELF (`ElfInspector`)**:
  - Análisis estático previo a la ejecución: lee encabezados ELF, arquitectura de máquina, bitness (32/64 bit), endianness, intérprete dinámico y símbolos de bibliotecas compartidas.
  - Detección de funciones y syscalls sensibles (`unlink`, `unlinkat`, `rmdir`, `system`, `popen`, `execve`, `ptrace`, `kill`, `socket`, `connect`, `mount`, `reboot`, `setuid`, `mprotect`).
  - Alerta preventiva en el diálogo de ejecución: si el binario C contiene llamadas de riesgo, se muestra el diálogo `showPreExecutionAuditWarningDialog` detallando cada riesgo antes de ejecutar.
- **Nueva Tarjeta en el Diálogo de Auditoría: "Lectura y Detección de Syscalls en Vivo"**:
  - Indicador de estado del monitor en tiempo real (`MONITOREANDO`, `FINALIZADO`, `EN ESPERA`).
  - Syscall activa actual con nombre, número, PID, categoría y argumentos de registros.
  - Tabla de desglose de las syscalls más frecuentes con insignias de riesgo (`CRÍTICO`, `ALTO`, `MEDIO`, `NORMAL`).
  - Métricas de lecturas (`syscr`) y escrituras (`syscw`).
- **Integración en Pestaña Script y Detalles de Propiedades**:
  - Reconocimiento automático de ejecutables nativos ELF compilados en C/C++, mostrando su arquitectura, tipo de enlazado y reporte de seguridad.

---

# OpenManager v1.9.43: Sistema Avanzado de Auditoría de Scripts Shell (.sh) y Supresión de Bucle de Notificaciones

### 🛡️ Sistema Integral de Auditoría de Scripts (.sh) Antes y Durante la Ejecución
- **Alerta Preventiva Previa a la Ejecución (`showPreExecutionAuditWarningDialog`)**:
  - Al pulsar el botón "EJECUTAR" en cualquier script shell o binario, el motor audita de forma estática su contenido. Si detecta operaciones potencialmente peligrosas (borrado de datos, comandos root, conexiones de red o accesos a particiones de sistema), presenta una alerta clara indicando la cantidad exacta de riesgos por categoría y permitiendo auditar las líneas directamente o continuar con la ejecución bajo conocimiento del usuario.
- **Visor Interactivo de Código con Resaltado de Líneas Advertidas (`showFullCodeDialog`)**:
  - Visor monospaciado con numeración de líneas (`01`, `02`, ...), resaltando en fondo ámbar/rojizo con el marcador `⚠️` cada línea con operaciones críticas detectadas.
  - Título con conteo de líneas advertidas y botón directo para copiar el código completo al portapapeles.
- **Auditoría Integrada en la Pestaña Script de Propiedades**:
  - La pestaña "Script" de las Propiedades del Archivo ahora incorpora una fila interactiva de **Auditoría de Seguridad**:
    - `🛡️ Script verificado (Limpio)` o `⚠️ X riesgos detectados`.
    - Al tocar, abre inmediatamente el desglose completo por categorías y el visor de código con líneas resaltadas.
- **Tarjeta de Auditoría Estática en el Diálogo de Auditoría de Terminal (`ScriptAuditDialogFragment`)**:
  - Al abrir el diálogo de auditoría desde la terminal (icono de escudo en la barra de herramientas o menú):
    - Muestra la nueva tarjeta **Auditoría Estática de Código Fuente** con el estado (`LIMPIO` o `X RIESGOS`), desglose de borrados, llamadas a superusuario, conexiones de red y accesos a particiones de sistema.
    - Botón para examinar el código y líneas advertidas directamente en cualquier momento durante o después de la ejecución.
    - La exportación de registro (`Copiar Registro`) ahora incluye tanto los hallazgos estáticos del código fuente como la telemetría en tiempo real.

---

### 🔇 Supresión Definitiva del Bucle de Notificaciones al Cerrar Scripts
- **Control de Terminación por el Usuario (`isTerminatedByUser`)**:
  - Se identificó y resolvió la condición de carrera donde, al pulsar "Terminar" desde la notificación en segundo plano, el cierre forzado del proceso (`SIGKILL`) emitía concurrentemente un evento `TerminalSession.onSessionFinished` a través del hilo PTY, lo que provocaba que el servicio recreara inmediatamente una nueva notificación de "Script Terminado", entrando en un bucle infinito de notificaciones.
  - Con el flag atómico `isTerminatedByUser`, cualquier callback posterior al cierre voluntario por parte del usuario es silenciado de inmediato, cancelando la notificación y deteniendo el servicio en primer plano sin duplicados.

---

### 🌐 Interceptación Heredable en Subshells y Prevención de Errores en Storage
- **Exportación de Funciones de Shell a Subshells Bash y POSIX**:
  - Se exportaron las funciones interceptoras (`export -f rm rmdir unlink 2>/dev/null || true`) en `om_shell_rc.sh`.
  - Se agregaron las variables de entorno `BASH_ENV` y `ENV` apuntando al script de inicialización del shell, permitiendo que cualquier script secundario o invocación `bash script.sh` herede las políticas sin intentar ejecutar shims en `filesDir/bin` que violen SELinux en Android 10+.

---

# OpenManager v1.9.42: Auditoría Integral y Blindaje de Selección, Copia, Mover y Ejecución de Scripts

### 🛡️ Blindaje Completo de Ejecución de Scripts y Prevención Definitiva de `rm: Permission denied`
- **Prioridad de Binarios de Sistema en `PATH`**:
  - Se colocó `/system/bin` al inicio absoluto de `EXTENDED_SYSTEM_PATH` (`/system/bin:/system/xbin:...`), garantizando que cualquier script (como `a.sh`) que ejecute `rm`, `rmdir`, etc. resuelva inmediatamente al ejecutable del sistema (`/system/bin/rm`) y nunca a directorios de datos de la app.
- **Limpieza Estricta de `files/bin`**:
  - Se eliminan automáticamente todos los archivos del directorio privado `binDir` excepto `apktool` y `.apk_path`. Se purga cualquier shim heredado o ejecutable que viole las políticas SELinux W^X (`execve` en `app_data_file`).
- **Soporte de `apktool` como Función de Shell**:
  - `apktool` se expone en `om_shell_rc.sh` mediante alias y función shell que invocan explícitamente `/system/bin/sh`, garantizando compatibilidad total sin violar restricciones SELinux en Android 10+.

---

### 🔍 Nueva UI de Auditoría de Scripts de Seguridad
- **Análisis de Seguridad en Diálogo de Scripts**:
  - Al abrir un script (`.sh`, binario ELF o ejecutable), el diálogo de opciones incluye una fila interactiva de **Auditoría**:
    - `🛡️ Script Seguro (0 avisos)` si no contiene comandos destructivos ni llamadas de red.
    - `⚠️ X avisos detectados` si detecta operaciones críticas.
- **Detección Exhaustiva de Operaciones**:
  - **Eliminación y Formateo**: Detección de comandos `rm`, `rmdir`, `unlink`, `truncate`, `dd if=`, `mkfs`, `fdisk`.
  - **Superusuario / Root**: Detección de llamadas a `su`, `sudo`, `magisk`, `ksud`.
  - **Conexiones de Red**: Detección de `curl`, `wget`, `nc`, `netcat`, `ssh`, `ping`.
  - **Rutas Críticas de Sistema**: Detección de accesos a `/system`, `/vendor`, `/dev/block`, `/data/data`, `/data/user`.
- **Visor de Código Completo con Líneas Numeradas**:
  - Diálogo que permite auditar línea por línea el contenido antes de decidir su ejecución o edición.

---

### ⚡ Perfeccionamiento y Corrección de Selección de Archivos
- **Corrección de Alternancia (Toggle) por Deslizamiento**:
  - Al deslizar sobre un archivo que ya estaba seleccionado, el sistema ahora lo **deselecciona** correctamente en lugar de volver a seleccionarlo o forzar una selección por rango, permitiendo desmarcar archivos individuales con un simple swipe.
- **Gestión Inteligente del Ancla de Rango**:
  - Al deseleccionar el elemento que servía de ancla, el puntero de rango se reubica automáticamente en el elemento seleccionado más cercano, o se reinicia a `-1` si ya no quedan archivos marcados.
- **Aislamiento Total al Navegar entre Directorios**:
  - Al cambiar de carpeta (`navigateTo`, `navigateUp`, `resetTo`, `onCurrentPathChanged`), cualquier selección activa se limpia automáticamente, eliminando selecciones fantasma entre directorios.
- **Poda Automática de Archivos Inexistentes**:
  - Al recargar la lista de archivos, cualquier elemento que haya sido eliminado o movido se purga automáticamente del conjunto de seleccionados.
- **Inmunidad del Directorio Padre `..`**:
  - El elemento `..` está estrictamente excluido de `makePathListForJob`, diálogos de confirmación de borrado, copia, movimiento y selección masiva.

---

### 🚀 Blindaje de Operaciones de Copia y Mover
- **Protección contra Movimiento en el Mismo Directorio (Self-Move)**:
  - Se bloquea el intento de mover archivos al mismo directorio donde ya se encuentran, notificando al usuario con `"El origen y el destino son el mismo directorio"`. El botón `Mover >>` / `<< Mover` se atenúa y desactiva de forma reactiva si ambos paneles apuntan a la misma carpeta.
- **Protección contra Bucles Recursivos (Mover/Copiar dentro de sí misma)**:
  - Se valida preventivamente que ninguna carpeta seleccionada sea ancestro de la carpeta de destino (`targetDirectory.startsWith(item.path)`). Se notifica inmediatamente evitando inicios de servicios innecesarios o bucles infinitos en disco.
- **Protección contra Escritura en Archivos Comprimidos**:
  - `canWriteTo` verifica si la ruta de destino es un archivo comprimido (`isArchivePath`) o solo lectura, bloqueando operaciones no soportadas e informando al usuario.

---

### 🧪 Pruebas Unitarias Automatizadas
- Nueva suite `SelectionCopyMoveLogicTest.kt` validando:
  - Alternancia y deselección de elementos ya seleccionados con actualización de ancla.
  - Bloqueo de auto-movimiento en el mismo directorio.
  - Bloqueo de copia o movimiento de carpetas dentro de sus propias subcarpetas.
  - Detección precisa del motor de auditoría de scripts en comandos destructivos, root, red y rutas críticas.

---

# OpenManager v1.9.41: Dynamic Directional Action Indicators (>> / <<) & MT-Style Selection Bar

### 🎯 Flechas Dinámicas de Destino (`>>` y `<<`) en Mover y Copiar
- **Orientación según el Panel Activo**:
  - Al seleccionar uno o varios archivos, los botones de **Copiar** y **Mover** adaptan automáticamente la posición de sus indicadores de dirección según el panel donde te encuentres:
    - **Panel Izquierdo (A)**: Las flechas apuntan hacia el panel derecho de destino:
      `Copiar >>` (o `Extraer >>` en archivos comprimidos)
      `Mover >>`
    - **Panel Derecho (B)**: Las flechas apuntan hacia el panel izquierdo de destino:
      `<< Copiar` (o `<< Extraer` en archivos comprimidos)
      `<< Mover`
  - Se eliminó la orientación fija exclusivamente a la derecha (`➔` o `->`), reflejando con exactitud la dirección real de la transferencia entre paneles duales idéntico a MT Manager.

---

### 📱 Barra Inferior de Selección MT Manager (5 Columnas)
- **Rediseño Completo de `bottomBarSelection`**:
  - **Columna 1: `Todo` / `Desmarcar`**: Muestra `Todo ($count)` al seleccionar archivos, o `Desmarcar` cuando todos los elementos del directorio están marcados. Pulsación corta para alternar selección completa; pulsación larga para invertir selección.
  - **Columna 2: `Copiar >>` / `<< Copiar`**: Copia o extrae al panel opuesto según la dirección activa.
  - **Columna 3: `Mover >>` / `<< Mover`**: Mueve los archivos al panel opuesto. Se desactiva y atenúa de forma reactiva si el origen es de solo lectura o un archivo ZIP/APK comprimido.
  - **Columna 4: `Borrar`**: Acceso directo para eliminar los archivos seleccionados con diálogo de confirmación.
  - **Columna 5: `Más...`**: Menú contextual con acciones avanzadas (`Invertir selección`, `Desmarcar todo`, `Renombrar`, `Propiedades`, `Intercambiar nombres`, `Comprimir a ZIP`, `Compartir`, `Exportar lista...`).

---

### 📋 Menú Contextual de Archivo MT (`dialog_mt_file_menu.xml`)
- Actualizadas las etiquetas de acción de la primera fila en el menú emergente:
  - Muestra `Copiar >>` / `Mover >>` cuando se abre desde el panel izquierdo.
  - Muestra `<< Copiar` / `<< Mover` cuando se abre desde el panel derecho.
  - Elimina el punto redundante (`•`) para garantizar legibilidad limpia y sin truncamiento en cualquier resolución.

---

### 🧪 Pruebas Automatizadas
- Nueva suite unitaria `DirectionalActionLogicTest.kt` validando la lógica direccional de etiquetas y alternancia de selección completa.
