/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.about

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import me.zhanghai.android.files.databinding.AboutFragmentBinding
import me.zhanghai.android.files.ui.LicensesDialogFragment
import me.zhanghai.android.files.util.createViewIntent
import me.zhanghai.android.files.util.startActivitySafe

class AboutFragment : Fragment() {
    private lateinit var binding: AboutFragmentBinding

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View =
        AboutFragmentBinding.inflate(inflater, container, false)
            .also { binding = it }
            .root

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)

        val activity = requireActivity() as AppCompatActivity
        activity.setSupportActionBar(binding.toolbar)
        activity.supportActionBar!!.setDisplayHomeAsUpEnabled(true)

        // Card 1: OpenManager repository, updates & licenses
        binding.versionLayout.setOnClickListener {
            me.zhanghai.android.files.update.UpdateChecker.checkUpdate(requireActivity(), isManual = true)
        }
        binding.checkUpdateLayout.setOnClickListener {
            me.zhanghai.android.files.update.UpdateChecker.checkUpdate(requireActivity(), isManual = true)
        }
        // Hold: how often updates are looked for (owner request), as in Settings.
        for (row in listOf(binding.versionLayout, binding.checkUpdateLayout)) {
            row.setOnLongClickListener {
                me.zhanghai.android.files.util.Haptics.longPress(it)
                me.zhanghai.android.files.update.UpdateChecker.showFrequencyDialog(requireActivity())
                true
            }
        }
        binding.gitHubLayout.setOnClickListener { startActivitySafe(GITHUB_URI.createViewIntent()) }
        binding.telegramLayout.setOnClickListener { startActivitySafe(TELEGRAM_URI.createViewIntent()) }
        binding.licensesLayout.setOnClickListener { LicensesDialogFragment.show(this) }
        binding.privacyPolicyLayout.setOnClickListener {
            startActivitySafe(PRIVACY_POLICY_URI.createViewIntent())
        }

        // Card 2: Author of OpenManager (Uamo11)
        binding.authorNameLayout.setOnClickListener {
            startActivitySafe(AUTHOR_WEB_URI.createViewIntent())
        }
        binding.authorWebsiteLayout.setOnClickListener {
            startActivitySafe(AUTHOR_WEB_URI.createViewIntent())
        }
        binding.authorGitHubLayout.setOnClickListener {
            startActivitySafe(AUTHOR_GITHUB_URI.createViewIntent())
        }

        // Card 3: donations (Binance app-first, PayPal, and Crypto modal).
        binding.donateBinanceButton.setOnClickListener {
            openBinanceDonation()
        }
        binding.donatePaypalButton.setOnClickListener {
            startActivitySafe(DONATE_PAYPAL_URI.createViewIntent())
        }
        binding.donateCryptoButton.setOnClickListener {
            CryptoDonateDialogFragment.show(childFragmentManager)
        }

        // Material Files, the project OpenManager started from: one line at the bottom.
        binding.baseProjectNote.setOnClickListener {
            startActivitySafe(BASE_PROJECT_GITHUB_URI.createViewIntent())
        }

        val scrollToAcknowledgements = activity.intent.getBooleanExtra(
            AboutActivity.EXTRA_SCROLL_TO_ACKNOWLEDGEMENTS,
            false
        )
        if (scrollToAcknowledgements) {
            binding.scrollView.post {
                binding.scrollView.smoothScrollTo(0, binding.baseProjectNote.top)
            }
        }
    }

    private fun openBinanceDonation() {
        val candidates = buildList {
            for (pkg in BINANCE_PACKAGES) {
                add(Intent(Intent.ACTION_VIEW, DONATE_BINANCE_URI).setPackage(pkg))
            }
            for (pkg in BINANCE_PACKAGES) {
                add(Intent(Intent.ACTION_VIEW, DONATE_BINANCE_SCHEME_URI).setPackage(pkg))
            }
            add(Intent(Intent.ACTION_VIEW, DONATE_BINANCE_SCHEME_URI))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                add(
                    Intent(Intent.ACTION_VIEW, DONATE_BINANCE_URI)
                        .addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
                )
            }
        }
        for (intent in candidates) {
            try {
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        startActivitySafe(DONATE_BINANCE_URI.createViewIntent())
    }

    companion object {
        private val GITHUB_URI by lazy { Uri.parse("https://github.com/uamo11/OpenManager") }
        private val TELEGRAM_URI by lazy { Uri.parse("https://t.me/yOpenManager") }
        private val PRIVACY_POLICY_URI by lazy {
            Uri.parse("https://github.com/uamo11/OpenManager/blob/main/PRIVACY.md")
        }
        private val AUTHOR_WEB_URI by lazy { Uri.parse("https://uam.lol") }
        private val AUTHOR_GITHUB_URI by lazy { Uri.parse("https://github.com/uamo11") }
        internal const val DONATE_BINANCE_URL = "https://app.binance.com/uni-qr/EVqNr5tY"
        internal const val DONATE_BINANCE_SCHEME_URL = "bnc://app.binance.com/uni-qr/EVqNr5tY"
        internal val BINANCE_PACKAGES = listOf("com.binance.dev", "com.binance.uk", "com.binance.us")
        internal const val DONATE_PAYPAL_URL = "https://www.paypal.me/shhkk"
        private val DONATE_BINANCE_URI by lazy { Uri.parse(DONATE_BINANCE_URL) }
        private val DONATE_BINANCE_SCHEME_URI by lazy { Uri.parse(DONATE_BINANCE_SCHEME_URL) }
        private val DONATE_PAYPAL_URI by lazy { Uri.parse(DONATE_PAYPAL_URL) }
        private val BASE_PROJECT_GITHUB_URI by lazy {
            Uri.parse("https://github.com/zhanghai/MaterialFiles")
        }
    }
}
