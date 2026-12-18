package com.music.myusiq.ui

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import com.music.myusiq.R

class LyricsSettingsFragment : Fragment(R.layout.fragment_settings_lyrics) {
    private lateinit var themeManager: ThemeSettingsManager
    private lateinit var tvGlobalOffset: TextView
    private var globalOffsetMs: Long = 0L

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val header = view.findViewById<View>(R.id.lyricsHeader)
        header.findViewById<TextView>(R.id.tvHeaderTitle).setText(R.string.lyrics_settings)
        header.findViewById<TextView>(R.id.tvHeaderSubtitle).visibility = View.GONE
        header.findViewById<View>(R.id.btnBack).apply {
            visibility = View.VISIBLE
            setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        }

        themeManager = ThemeSettingsManager(requireContext())

        val switchOverlay = view.findViewById<MaterialSwitch>(R.id.switchLyricOverlay)
        val switchMinimalist = view.findViewById<MaterialSwitch>(R.id.switchSingleLineLyrics)
        val switchTapToSeek = view.findViewById<MaterialSwitch>(R.id.switchTapToSeekLyrics)
        val switchFocusBlur = view.findViewById<MaterialSwitch>(R.id.switchLyricFocusBlur)

        viewLifecycleOwner.lifecycleScope.launch {
            switchOverlay.isChecked = themeManager.useLyricOverlayFlow.first()
            switchMinimalist.isChecked = themeManager.useSingleLineLyricsFlow.first()
            switchTapToSeek.isChecked = com.music.myusiq.utils.MyusiqPrefs.isTapLyricToSeekEnabled(requireContext())
            switchFocusBlur?.isChecked = themeManager.useLyricFocusBlurFlow.first()
        }

        switchOverlay.setOnCheckedChangeListener { _, isChecked ->
            viewLifecycleOwner.lifecycleScope.launch {
                themeManager.saveUseLyricOverlay(isChecked)
            }
        }

        switchMinimalist.setOnCheckedChangeListener { _, isChecked ->
            viewLifecycleOwner.lifecycleScope.launch {
                themeManager.saveUseSingleLineLyrics(isChecked)
            }
        }

        switchTapToSeek.setOnCheckedChangeListener { _, isChecked ->
            com.music.myusiq.utils.MyusiqPrefs.setTapLyricToSeekEnabled(requireContext(), isChecked)
        }

        switchFocusBlur?.setOnCheckedChangeListener { _, isChecked ->
            viewLifecycleOwner.lifecycleScope.launch {
                themeManager.saveUseLyricFocusBlur(isChecked)
            }
        }

        // Global lyric offset: applies on top of the per-song offset in the player.
        tvGlobalOffset = view.findViewById(R.id.tvGlobalLyricOffset)
        globalOffsetMs = com.music.myusiq.utils.MyusiqPrefs.globalLyricOffsetMs(requireContext())
        updateGlobalOffsetUi()
        view.findViewById<View>(R.id.btnGlobalOffsetMinus).setOnClickListener {
            setGlobalOffset(globalOffsetMs - OFFSET_STEP_MS)
        }
        view.findViewById<View>(R.id.btnGlobalOffsetPlus).setOnClickListener {
            setGlobalOffset(globalOffsetMs + OFFSET_STEP_MS)
        }
        view.findViewById<View>(R.id.btnGlobalOffsetReset).setOnClickListener {
            setGlobalOffset(0L)
        }

        view.bindSwitchRows()
    }

    private fun setGlobalOffset(ms: Long) {
        globalOffsetMs = ms.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)
        com.music.myusiq.utils.MyusiqPrefs.setGlobalLyricOffsetMs(requireContext(), globalOffsetMs)
        updateGlobalOffsetUi()
    }

    private fun updateGlobalOffsetUi() {
        val seconds = globalOffsetMs / 1000.0
        tvGlobalOffset.text = getString(
            R.string.lyrics_global_offset_value,
            String.format(Locale.US, "%+.1fs", seconds),
        )
    }

    companion object {
        const val KEY_GLOBAL_LYRIC_OFFSET_MS =
            com.music.myusiq.utils.MyusiqPrefs.KEY_GLOBAL_LYRIC_OFFSET_MS
        const val OFFSET_STEP_MS = 500L
        const val MAX_OFFSET_MS = 30_000L
    }
}
