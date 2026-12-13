/*
 * Copyright (c) 2018 Hai Zhang <dreaming.in.code.zh@gmail.com>
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.about

import android.net.Uri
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

        // Card 3: donations (the same two ways as yNotes).
        binding.donateBinanceButton.setOnClickListener {
            startActivitySafe(DONATE_BINANCE_URI.createViewIntent())
        }
        binding.donatePaypalButton.setOnClickListener {
            startActivitySafe(DONATE_PAYPAL_URI.createViewIntent())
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

    companion object {
        private val GITHUB_URI = Uri.parse("https://github.com/uamo11/OpenManager")
        private val TELEGRAM_URI = Uri.parse("https://t.me/yOpenManager")
        private val PRIVACY_POLICY_URI =
            Uri.parse("https://github.com/uamo11/OpenManager/blob/main/PRIVACY.md")
        private val AUTHOR_WEB_URI = Uri.parse("https://uam.lol")
        private val AUTHOR_GITHUB_URI = Uri.parse("https://github.com/uamo11")
        internal const val DONATE_BINANCE_URL = "https://app.binance.com/uni-qr/EVqNr5tY"
        internal const val DONATE_PAYPAL_URL = "https://www.paypal.me/shhkk"
        private val DONATE_BINANCE_URI = Uri.parse(DONATE_BINANCE_URL)
        private val DONATE_PAYPAL_URI = Uri.parse(DONATE_PAYPAL_URL)
        private val BASE_PROJECT_GITHUB_URI = Uri.parse("https://github.com/zhanghai/MaterialFiles")
    }
}
