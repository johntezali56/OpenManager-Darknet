/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.html

/**
 * The colors a web page (HTML or MHTML) is read in. [ORIGINAL] leaves the page as it was
 * written; the others lay a style sheet over it that sets the background, the text, headings,
 * links, borders, tables and code, and leaves pictures, SVG, video and canvas as they are
 * (nothing is inverted).
 */
enum class HtmlReadingTheme(
    val key: String,
    private val colors: Colors?
) {
    ORIGINAL("original", null),
    LIGHT(
        "light",
        Colors(
            background = "#FFFFFF", text = "#1F1F1F", heading = "#000000", link = "#1A5FB4",
            visited = "#6A3FA0", border = "#D0D0D0", surface = "#F3F3F3", code = "#F0F2F5", dark = false
        )
    ),
    SEPIA(
        "sepia",
        Colors(
            background = "#FBF0D9", text = "#4F3824", heading = "#3B2A1A", link = "#A0522D",
            visited = "#7B4A8C", border = "#DFD3BD", surface = "#F3E5C8", code = "#EFE0C2", dark = false
        )
    ),
    DARK(
        "dark",
        Colors(
            background = "#121212", text = "#E0E0E0", heading = "#FFFFFF", link = "#8AB4F8",
            visited = "#C58AF9", border = "#3C3C3C", surface = "#1E1E1E", code = "#262626", dark = true
        )
    ),
    AMOLED(
        "amoled",
        Colors(
            background = "#000000", text = "#D8D8D8", heading = "#FFFFFF", link = "#8AB4F8",
            visited = "#C58AF9", border = "#2A2A2A", surface = "#0D0D0D", code = "#141414", dark = true
        )
    );

    class Colors(
        val background: String,
        val text: String,
        val heading: String,
        val link: String,
        val visited: String,
        val border: String,
        val surface: String,
        val code: String,
        val dark: Boolean
    )

    /** The page's background under this theme, as `#RRGGBB`; null for the page's own. */
    val backgroundColor: String?
        get() = colors?.background

    val isDark: Boolean
        get() = colors?.dark == true

    /**
     * The style sheet laid over the page; empty for [ORIGINAL]. Its rules are `!important` on
     * plain element selectors only, so the read-aloud highlight (`.om-tts-active`, a class)
     * still wins over them; the find-in-page highlight is drawn by the WebView, not by CSS.
     */
    fun css(): String {
        val c = colors ?: return ""
        return buildString {
            append(":root{color-scheme:").append(if (c.dark) "dark" else "light").append(";}\n")
            append("html,body{background-color:").append(c.background).append("!important;color:")
                .append(c.text).append("!important;}\n")
            append(TEXT_ELEMENTS).append("{background-color:transparent!important;color:").append(c.text)
                .append("!important;border-color:").append(c.border).append("!important;")
                .append("text-shadow:none!important;}\n")
            append("h1,h2,h3,h4,h5,h6{color:").append(c.heading).append("!important;}\n")
            append("a,a *{color:").append(c.link).append("!important;}\n")
            append("a:visited,a:visited *{color:").append(c.visited).append("!important;}\n")
            append("pre,code,kbd,samp,tt{background-color:").append(c.code).append("!important;color:")
                .append(c.text).append("!important;border-color:").append(c.border).append("!important;}\n")
            append("pre *,code *{background-color:transparent!important;}\n")
            append("th,thead td{background-color:").append(c.surface).append("!important;}\n")
            append("hr{border-color:").append(c.border).append("!important;background-color:")
                .append(c.border).append("!important;}\n")
            append("input,textarea,select,button{background-color:").append(c.surface)
                .append("!important;color:").append(c.text).append("!important;border-color:")
                .append(c.border).append("!important;}\n")
            append("mark{background-color:").append(if (c.dark) "#5C4B00" else "#FFF59D")
                .append("!important;color:").append(c.heading).append("!important;}\n")
        }
    }

    /** JavaScript that puts this theme's style sheet on the page, replacing or removing the last one. */
    fun script(): String =
        "(function(){var id='$STYLE_ID';var css=${jsString(css())};" +
            "var s=document.getElementById(id);" +
            "if(!css){if(s&&s.parentNode)s.parentNode.removeChild(s);return;}" +
            "if(!s){s=document.createElement('style');s.id=id;}" +
            "s.textContent=css;" +
            "var p=document.head||document.documentElement;if(!p)return;" +
            // Last in the page, after the page's own sheets.
            "p.appendChild(s);})();"

    companion object {
        const val STYLE_ID = "om-reading-theme"

        /**
         * Elements that hold text or wrap it. Pictures, SVG, video, canvas and frames are not
         * in the list: their colors stay as drawn.
         */
        private const val TEXT_ELEMENTS =
            "div,p,span,section,article,main,header,footer,nav,aside,ul,ol,li,dl,dt,dd," +
                "h1,h2,h3,h4,h5,h6,blockquote,figure,figcaption,table,caption,thead,tbody,tfoot,tr,th,td," +
                "label,strong,b,em,i,u,s,small,big,sub,sup,font,center,cite,q,abbr,address,time," +
                "details,summary,form,fieldset,legend,dfn,var,del,ins"

        fun fromKey(key: String?): HtmlReadingTheme? = values().firstOrNull { it.key == key }

        /**
         * The theme a page opens in: the one picked from the menu, kept as it was even when the
         * system's dark mode changes; until one is picked, dark when the system is dark and the
         * page's own colors when it is not.
         */
        fun initial(savedKey: String?, systemDark: Boolean, amoled: Boolean = false): HtmlReadingTheme =
            fromKey(savedKey) ?: when {
                systemDark && amoled -> AMOLED
                systemDark -> DARK
                else -> ORIGINAL
            }

        internal fun jsString(text: String): String {
            val sb = StringBuilder(text.length + 2).append('\'')
            for (ch in text) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '\'' -> sb.append("\\'")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '<' -> sb.append("\\u003C")
                    ' ' -> sb.append("\\u2028")
                    ' ' -> sb.append("\\u2029")
                    else -> sb.append(ch)
                }
            }
            return sb.append('\'').toString()
        }
    }
}
