/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.tts

import android.view.View
import android.webkit.WebView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import me.zhanghai.android.files.BuildConfig
import me.zhanghai.android.files.R
import me.zhanghai.android.files.databinding.ReadAloudBarBinding
import org.json.JSONTokener

/**
 * Reads aloud a page shown in a [WebView] one block at a time (paragraph, heading, list item),
 * from the first one on screen, highlighting the block being read and keeping it in view. The
 * book viewer and the HTML viewer share it, with the same bar as the PDF viewer.
 */
class WebViewReadAloud(
    private val activity: AppCompatActivity,
    private val webView: WebView,
    private val bar: ReadAloudBarBinding,
    /** The bar was shown or hidden: the owner moves its insets. */
    private val onBarShownChanged: () -> Unit = {}
) {
    /** The page's language when the owner knows it; otherwise it is guessed from the page's text. */
    var language: String? = null

    private var player: ReadAloudPlayer? = null
    private var playing = false
    private var paragraph = 0
    private var count = 0
    private var pageLanguage: String? = null

    val isOpen: Boolean
        get() = bar.root.visibility == View.VISIBLE

    init {
        bar.readAloudPlayPause.setOnClickListener { toggle() }
        bar.readAloudPrevious.setOnClickListener { move(-1) }
        bar.readAloudNext.setOnClickListener { move(1) }
        bar.readAloudSpeed.text = ReadAloudPlayer.rateLabel(ReadAloudPlayer.savedRate(activity))
        bar.readAloudSpeed.setOnClickListener {
            val player = player ?: return@setOnClickListener
            val rate = ReadAloudPlayer.nextRate(player.rate)
            player.changeRate(rate)
            ReadAloudPlayer.save(activity, rate, player.enginePackage)
            bar.readAloudSpeed.text = ReadAloudPlayer.rateLabel(rate)
        }
        bar.readAloudEngine.setOnClickListener { showEngineDialog() }
        bar.readAloudClose.setOnClickListener { close() }
    }

    private val alive: Boolean
        get() = !activity.isFinishing && !activity.isDestroyed

    fun start() {
        if (isOpen) {
            if (!playing) toggle()
            return
        }
        bar.root.visibility = View.VISIBLE
        onBarShownChanged()
        if (player == null) {
            player = ReadAloudPlayer(
                activity, ReadAloudPlayer.savedEngine(activity), ReadAloudPlayer.savedRate(activity), callback
            )
        }
        webView.evaluateJavascript(PAGE_JS) { countJson ->
            if (!alive) return@evaluateJavascript
            count = countJson?.toIntOrNull() ?: 0
            if (count <= 0) {
                if (BuildConfig.DEBUG) android.util.Log.i(LOG_TAG, "web paragraphs=0")
                Toast.makeText(activity, R.string.docx_error_empty, Toast.LENGTH_SHORT).show()
                close()
                return@evaluateJavascript
            }
            val known = language
            if (known != null) {
                pageLanguage = known
                begin()
            } else {
                webView.evaluateJavascript("window.__omTts.sample()") { sampleJson ->
                    if (!alive) return@evaluateJavascript
                    pageLanguage = ReadAloudText.languageTag(parseJsString(sampleJson))
                    begin()
                }
            }
        }
    }

    /** From the first block on screen. */
    private fun begin() {
        webView.evaluateJavascript("window.__omTts.first()") { firstJson ->
            if (!alive) return@evaluateJavascript
            val first = firstJson?.toIntOrNull() ?: 0
            if (BuildConfig.DEBUG) {
                android.util.Log.i(LOG_TAG, "web paragraphs=$count first=$first language=$pageLanguage")
            }
            playing = true
            updateUi()
            speakParagraph(first)
        }
    }

    private val callback = object : ReadAloudPlayer.Callback {
        override fun onReadAloudReady() {
            if (playing) player?.resume()
        }

        override fun onReadAloudUnavailable() {
            Toast.makeText(activity, R.string.om_tts_no_engine, Toast.LENGTH_LONG).show()
            playing = false
            updateUi()
        }

        override fun onReadAloudUnitDone(unit: Int) {
            if (playing && unit == paragraph) speakParagraph(unit + 1)
        }
    }

    /** Highlights block [index], brings it on screen and, while playing, speaks it. */
    private fun speakParagraph(index: Int) {
        if (index >= count) {
            playing = false
            player?.stop()
            updateUi()
            Toast.makeText(activity, R.string.om_tts_finished, Toast.LENGTH_SHORT).show()
            return
        }
        val target = index.coerceAtLeast(0)
        paragraph = target
        updateUi()
        webView.evaluateJavascript("window.__omTts.go($target)") { textJson ->
            if (!alive || target != paragraph) return@evaluateJavascript
            val text = parseJsString(textJson)
            val player = player ?: return@evaluateJavascript
            if (!playing) {
                player.stop()
                return@evaluateJavascript
            }
            player.speak(target, ReadAloudText.chunks(text), 0, pageLanguage)
        }
    }

    private fun toggle() {
        val player = player ?: return
        if (playing) {
            playing = false
            player.pause()
        } else {
            playing = true
            if (player.unit == paragraph) player.resume() else speakParagraph(paragraph)
        }
        updateUi()
    }

    private fun move(delta: Int) {
        if (count <= 0) return
        val target = (paragraph + delta).coerceIn(0, count - 1)
        if (!playing) player?.stop()
        speakParagraph(target)
    }

    fun close() {
        playing = false
        player?.stop()
        if (isOpen) {
            bar.root.visibility = View.GONE
            onBarShownChanged()
        }
        webView.evaluateJavascript("window.__omTts && window.__omTts.clear()", null)
    }

    /** Another page is loading: what was found in this one is gone with it. */
    fun pageChanged() {
        playing = false
        player?.stop()
        count = 0
        if (isOpen) {
            bar.root.visibility = View.GONE
            onBarShownChanged()
        }
    }

    fun shutdown() {
        player?.shutdown()
        player = null
    }

    private fun updateUi() {
        bar.readAloudPlayPause.setImageResource(
            if (playing) R.drawable.ic_pause_24dp else R.drawable.ic_play_arrow_24dp
        )
        bar.readAloudPlayPause.contentDescription = activity.getString(
            if (playing) R.string.om_video_pip_pause else R.string.om_video_pip_play
        )
        bar.readAloudStatus.text = if (count > 0) {
            activity.getString(R.string.om_tts_paragraph_format, paragraph + 1, count)
        } else {
            ""
        }
    }

    private fun showEngineDialog() {
        val player = player ?: return
        val engines = player.engines()
        if (engines.isEmpty()) {
            Toast.makeText(activity, R.string.om_tts_no_engine, Toast.LENGTH_LONG).show()
            return
        }
        val current = player.currentEngine()
        val checked = engines.indexOfFirst { it.first == current }
        MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.om_tts_engine)
            .setSingleChoiceItems(engines.map { it.second }.toTypedArray(), checked) { dialog, which ->
                val pkg = engines[which].first
                player.changeEngine(pkg)
                ReadAloudPlayer.save(activity, player.rate, pkg)
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun parseJsString(json: String?): String =
        runCatching { JSONTokener(json ?: "null").nextValue() as? String }.getOrNull().orEmpty()

    companion object {
        /** What the E2E reads to see the blocks a page has to read (debug builds only). */
        private const val LOG_TAG = "OMTts"

        private val PAGE_JS = """
(function () {
  if (window.__omTts) return window.__omTts.list.length;
  var BLOCK = /^(P|H[1-6]|LI|BLOCKQUOTE|TD|TH|PRE|DT|DD|FIGCAPTION|CAPTION|DIV|SECTION|ARTICLE|BODY|HEADER|FOOTER|ASIDE|TABLE|UL|OL|DL)$/;
  var WORD = /[0-9A-Za-z\u00C0-\u1FFF\u2070-\u2FFF\u3040-\uFFEF]/;
  var root = document.querySelector('.doc-paper') || document.body;
  var style = document.createElement('style');
  style.textContent = '.om-tts-active{background-color:rgba(124,108,242,.22)!important;border-radius:6px;' +
    'box-shadow:0 0 0 4px rgba(124,108,242,.22);}';
  document.head.appendChild(style);
  var walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, {
    acceptNode: function (n) {
      var name = n.nodeName;
      if (name === 'SCRIPT' || name === 'STYLE' || name === 'NOSCRIPT' || name === 'TEMPLATE') {
        return NodeFilter.FILTER_REJECT;
      }
      // What a web page hides (menus, dialogs) is not read.
      if (n.nodeType === 1 && n !== root &&
          (n.hidden || window.getComputedStyle(n).display === 'none')) {
        return NodeFilter.FILTER_REJECT;
      }
      return NodeFilter.FILTER_ACCEPT;
    }
  });
  var list = [], last = null, node;
  while ((node = walker.nextNode())) {
    if (node.nodeType === 1) {
      if (node.nodeName === 'BR' && last) last.t += ' ';
      continue;
    }
    var v = node.nodeValue;
    if (!v) continue;
    var el = node.parentNode;
    while (el && el !== root && !BLOCK.test(el.nodeName)) el = el.parentNode;
    if (!el) el = root;
    if (last && last.e === el) { last.t += v; continue; }
    if (!/\S/.test(v)) continue;
    last = { e: el, t: v };
    list.push(last);
  }
  list = list.filter(function (x) {
    x.t = x.t.replace(/\s+/g, ' ').trim();
    return WORD.test(x.t);
  });
  var tts = { list: list, cur: -1 };
  tts.clear = function () {
    if (tts.cur >= 0 && tts.list[tts.cur]) tts.list[tts.cur].e.classList.remove('om-tts-active');
    tts.cur = -1;
  };
  tts.first = function () {
    for (var i = 0; i < tts.list.length; i++) {
      if (tts.list[i].e.getBoundingClientRect().bottom > 0) return i;
    }
    return 0;
  };
  tts.go = function (i) {
    var item = tts.list[i];
    if (!item) return null;
    tts.clear();
    tts.cur = i;
    item.e.classList.add('om-tts-active');
    var r = item.e.getBoundingClientRect(), h = window.innerHeight;
    if (r.top < h * 0.08 || r.bottom > h * 0.85) {
      var top = r.height > h * 0.6 ? r.top - h * 0.08 : r.top - h * 0.3;
      window.scrollTo({ top: window.pageYOffset + top, behavior: 'smooth' });
    }
    return item.t;
  };
  tts.sample = function () {
    var s = '';
    for (var i = 0; i < tts.list.length && s.length < 4000; i++) s += tts.list[i].t + ' ';
    return s;
  };
  window.__omTts = tts;
  return list.length;
})();
""".trimIndent()
    }
}
