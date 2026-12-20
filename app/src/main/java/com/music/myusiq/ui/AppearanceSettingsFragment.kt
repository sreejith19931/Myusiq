package com.music.myusiq.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import com.google.android.material.materialswitch.MaterialSwitch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.PaletteSwatch
import com.music.myusiq.R

class AppearanceSettingsFragment : Fragment(R.layout.fragment_settings_appearance) {
    private lateinit var themeManager: ThemeSettingsManager
    private val viewModel: PlaybackViewModel by activityViewModels()
    private var isInitialSetup = true
    private var selectedThemeMode = "system"

    private val requestAudioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { isPermissionGranted ->
        if (isPermissionGranted) {
            updateFftVisualizerPref(true)
            viewModel.notifySettingsChanged()
        } else {
            updateFftVisualizerPref(false)
            view?.findViewById<MaterialSwitch>(R.id.switchFftVisualizer)?.isChecked = false
            Toast.makeText(requireContext(), R.string.audio_permission_required_for_waveform, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        themeManager = ThemeSettingsManager(requireContext())

        val header = view.findViewById<View>(R.id.appearanceHeader)
        header.findViewById<TextView>(R.id.tvHeaderTitle).text = getString(R.string.appearance_title)
        header.findViewById<TextView>(R.id.tvHeaderSubtitle).visibility = View.GONE
        header.findViewById<View>(R.id.btnBack).apply {
            visibility = View.VISIBLE
            setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        }

        val themeCards = mapOf(
            "light" to view.findViewById<MaterialCardView>(R.id.cardThemeLight),
            "dark" to view.findViewById<MaterialCardView>(R.id.cardThemeDark),
            "system" to view.findViewById<MaterialCardView>(R.id.cardThemeSystem),
        )
        paintThemePreviews(view)
        val switchColorPalette = view.findViewById<MaterialSwitch>(R.id.switchColorPalette)
        val layoutColorSwatches = view.findViewById<View>(R.id.layoutColorSwatches)
        val switchAlbumArtTheming = view.findViewById<MaterialSwitch>(R.id.switchAlbumArtTheming)
        val switchBlurredBackground = view.findViewById<MaterialSwitch>(R.id.switchBlurredBackground)
        val switchFftVisualizer = view.findViewById<MaterialSwitch>(R.id.switchFftVisualizer)
        val switchAppTypography = view.findViewById<MaterialSwitch>(R.id.switchAppTypography)
        val switchSkipTips = view.findViewById<MaterialSwitch>(R.id.switchSkipTips)

        // Wait for the saved values before accepting taps, so a fast tap cannot
        // write a default over the stored theme or palette.
        themeCards.values.forEach { it.isEnabled = false }
        switchColorPalette.isEnabled = false
        switchAlbumArtTheming.isEnabled = false
        switchBlurredBackground.isEnabled = false
        switchFftVisualizer.isEnabled = false
        switchAppTypography.isEnabled = false
        switchSkipTips.isEnabled = false

        val swatches = mapOf(
            "system_colors" to view.findViewById<View>(R.id.paletteDefault),
            "palette_midnight" to view.findViewById<View>(R.id.paletteMidnight),
            "palette_slate" to view.findViewById<View>(R.id.paletteSlate),
            "palette_forest" to view.findViewById<View>(R.id.paletteForest),
            "palette_charcoal" to view.findViewById<View>(R.id.paletteCharcoal),
            "palette_royal" to view.findViewById<View>(R.id.paletteRoyal)
        )

        swatches.forEach { (id, v) ->
            val name = when(id) {
                "palette_midnight" -> getString(R.string.midnight_pro)
                "palette_slate" -> getString(R.string.slate_blue)
                "palette_forest" -> getString(R.string.forest_luxury)
                "palette_charcoal" -> getString(R.string.charcoal_gold)
                "palette_royal" -> getString(R.string.royal_purple)
                else -> getString(R.string.system_default)
            }
            setupPaletteItem(v, id, name)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            val currentMode = themeManager.themeModeFlow.first()
            val currentStyle = themeManager.colorStyleFlow.first()
            val useAlbumArt = themeManager.useAlbumArtThemingFlow.first()
            val useBlurredBg = themeManager.useBlurredBackgroundFlow.first()
            val useCustomFont = themeManager.useCustomFontFlow.first()

            if (!isAdded) return@launch

            isInitialSetup = true

            // Theme Mode preview cards
            selectedThemeMode = when (currentMode) {
                "light" -> "light"
                "dark" -> "dark"
                else -> "system"
            }
            updateThemeCards(themeCards, selectedThemeMode)

            // Custom Palette Toggle
            val isCustomActive = currentStyle != "system_colors"
            switchColorPalette.isChecked = isCustomActive
            layoutColorSwatches.visibility = if (isCustomActive) View.VISIBLE else View.GONE
            
            swatches.forEach { (id, v) ->
                val isSelected = id == currentStyle
                v.findViewById<View>(R.id.cardCheckBadge)?.visibility = if (isSelected) View.VISIBLE else View.GONE
                (v as? MaterialCardView)?.strokeWidth = if (isSelected) 6 else 2
                (v as? MaterialCardView)?.strokeColor = if (isSelected) {
                    themeColor(androidx.appcompat.R.attr.colorPrimary)
                } else {
                    themeColor(com.google.android.material.R.attr.colorOutline)
                }
            }

            // Adaptive Colors
            switchAlbumArtTheming.isChecked = useAlbumArt
            switchBlurredBackground.isChecked = useBlurredBg
            switchAppTypography.isChecked = useCustomFont

            // FFT
            switchFftVisualizer.isChecked =
                com.music.myusiq.utils.MyusiqPrefs.bool(com.music.myusiq.utils.MyusiqPrefs.get(requireContext()), com.music.myusiq.utils.MyusiqPrefs.KEY_FFT_VISUALIZER, false)
            switchSkipTips.isChecked = com.music.myusiq.utils.MyusiqPrefs.skipTips(requireContext())

            themeCards.values.forEach { it.isEnabled = true }
            switchColorPalette.isEnabled = true
            switchAlbumArtTheming.isEnabled = true
            switchBlurredBackground.isEnabled = true
            switchFftVisualizer.isEnabled = true
            switchAppTypography.isEnabled = true
            switchSkipTips.isEnabled = true
            isInitialSetup = false
            view.bindSwitchRows()
        }

        setupListeners(themeCards, switchColorPalette, swatches, switchAlbumArtTheming, switchBlurredBackground, switchFftVisualizer, switchAppTypography, switchSkipTips)
        view.bindSwitchRows()
    }

    private fun setupListeners(
        themeCards: Map<String, MaterialCardView>,
        switchColorPalette: MaterialSwitch,
        swatches: Map<String, View>,
        switchAlbumArtTheming: MaterialSwitch,
        switchBlurredBackground: MaterialSwitch,
        switchFftVisualizer: MaterialSwitch,
        switchAppTypography: MaterialSwitch,
        switchSkipTips: MaterialSwitch
    ) {
        themeCards.forEach { (selection, card) ->
            card.setOnClickListener {
                // The saved card is drawn after the load; that is not a tap.
                if (isInitialSetup || selection == selectedThemeMode) return@setOnClickListener
                selectedThemeMode = selection
                updateThemeCards(themeCards, selection)
                viewLifecycleOwner.lifecycleScope.launch {
                    themeManager.saveThemeMode(selection)
                    themeManager.applyThemeMode(selection)
                    com.music.myusiq.service.WidgetThemeSync.syncIfThemeChanged(requireContext())
                    // The Activity handles the uiMode change itself and repaints
                    // the page, the player and the chrome in place. System mode
                    // follows the phone theme again at once.
                }
            }
        }

        switchColorPalette.setOnCheckedChangeListener { _, isChecked ->
            if (isInitialSetup) return@setOnCheckedChangeListener
            if (isChecked) {
                // Never pick Midnight behind the user's back: show the list and
                // keep the palette that is in use.
                view?.findViewById<View>(R.id.layoutColorSwatches)?.isVisible = true
            } else {
                viewLifecycleOwner.lifecycleScope.launch {
                    com.music.myusiq.utils.MyusiqPrefs.setCachedColorStyle(requireContext(), "system_colors")
                    themeManager.saveColorStyle("system_colors")
                    activity?.recreate()
                }
            }
        }

        swatches.forEach { (styleKey, v) ->
            v.setOnClickListener {
                viewLifecycleOwner.lifecycleScope.launch {
                    val current = themeManager.colorStyleFlow.first()
                    if (current != styleKey) {
                        com.music.myusiq.utils.MyusiqPrefs.setCachedColorStyle(requireContext(), styleKey)
                        themeManager.saveColorStyle(styleKey)
                        // The palette is the fallback for the cover colours, so
                        // the adaptive switch is left as the user set it.
                        activity?.recreate()
                    }
                }
            }
        }

        switchAlbumArtTheming.setOnCheckedChangeListener { _, isChecked ->
            if (isInitialSetup) return@setOnCheckedChangeListener
            viewLifecycleOwner.lifecycleScope.launch {
                themeManager.saveUseAlbumArtTheming(isChecked)
                if (!isChecked) {
                    viewModel.currentVibrantColor.value = null
                    viewModel.currentBgColor.value = null
                    viewModel.currentOnBgColor.value = null
                }
                // The player listens to the flow and repaints every button at
                // once; no restart or activity rebuild is needed.
                viewModel.notifySettingsChanged()
            }
        }

        switchBlurredBackground.setOnCheckedChangeListener { _, isChecked ->
            if (isInitialSetup) return@setOnCheckedChangeListener
            viewLifecycleOwner.lifecycleScope.launch {
                themeManager.saveUseBlurredBackground(isChecked)
                viewModel.notifySettingsChanged() // Notify PlayerFragment to update background
            }
        }

        switchFftVisualizer.setOnCheckedChangeListener { _, isChecked ->
            if (isInitialSetup) return@setOnCheckedChangeListener
            if (isChecked) {
                if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    updateFftVisualizerPref(true)
                    viewModel.notifySettingsChanged()
                } else {
                    requestAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            } else {
                updateFftVisualizerPref(false)
                viewModel.notifySettingsChanged()
            }
        }

        switchAppTypography.setOnCheckedChangeListener { _, isChecked ->
            if (isInitialSetup) return@setOnCheckedChangeListener
            com.music.myusiq.utils.MyusiqPrefs.setCachedUseCustomFont(requireContext(), isChecked)
            viewLifecycleOwner.lifecycleScope.launch {
                themeManager.saveUseCustomFont(isChecked)
                activity?.recreate()
            }
        }

        switchSkipTips.setOnCheckedChangeListener { _, isChecked ->
            if (isInitialSetup) return@setOnCheckedChangeListener
            com.music.myusiq.utils.MyusiqPrefs.setSkipTips(requireContext(), isChecked)
        }
    }

    private fun updateFftVisualizerPref(enabled: Boolean) {
        com.music.myusiq.utils.MyusiqPrefs.setFftVisualizerEnabled(requireContext(), enabled)
    }

    /** Paints the Light, Dark and System preview cards with real sample colours. */
    private fun paintThemePreviews(view: View) {
        val light = com.music.myusiq.utils.ThemePreviews.LIGHT
        val dark = com.music.myusiq.utils.ThemePreviews.DARK
        fun paint(bgId: Int, accentId: Int, textId: Int, bg: Int, accent: Int, text: Int) {
            view.findViewById<View>(bgId)?.setBackgroundColor(bg)
            view.findViewById<View>(accentId)?.setBackgroundColor(accent)
            view.findViewById<View>(textId)?.setBackgroundColor(text)
        }
        paint(R.id.previewLightBg, R.id.previewLightAccent, R.id.previewLightText, light.background, light.accent, light.text)
        paint(R.id.previewDarkBg, R.id.previewDarkAccent, R.id.previewDarkText, dark.background, dark.accent, dark.text)
        paint(R.id.previewSystemLightBg, R.id.previewSystemLightAccent, R.id.previewSystemLightText, light.background, light.accent, light.text)
        paint(R.id.previewSystemDarkBg, R.id.previewSystemDarkAccent, R.id.previewSystemDarkText, dark.background, dark.accent, dark.text)
    }

    /** Shows which card is chosen and gives each card its spoken label. */
    private fun updateThemeCards(themeCards: Map<String, MaterialCardView>, selected: String) {
        themeCards.forEach { (mode, card) ->
            val isSelected = mode == selected
            card.strokeWidth = if (isSelected) 4 else 2
            card.strokeColor = if (isSelected) {
                themeColor(androidx.appcompat.R.attr.colorPrimary)
            } else {
                themeColor(com.google.android.material.R.attr.colorOutline)
            }
            val label = when (mode) {
                "light" -> getString(R.string.light)
                "dark" -> getString(R.string.dark)
                else -> getString(R.string.system_default)
            }
            card.contentDescription = getString(R.string.theme_preview_content_desc, label)
            card.isSelected = isSelected
        }
    }

    /** One colour of the theme that is applied now, so a palette keeps its own border. */
    private fun themeColor(attr: Int): Int {
        val value = android.util.TypedValue()
        requireContext().theme.resolveAttribute(attr, value, true)
        return value.data
    }

    private fun setupPaletteItem(view: View, paletteId: String, name: String) {
        val tvPaletteName = view.findViewById<TextView>(R.id.tvPaletteName)
        val viewColorPrimary = view.findViewById<View>(R.id.viewColorPrimary)
        val viewColorSurface = view.findViewById<View>(R.id.viewColorSurface)
        
        tvPaletteName.text = name
        // The label keeps the theme ink from the layout, so it stays readable
        // in both Light and Dark.
        
        when (paletteId) {
            "system_colors" -> {
                viewColorPrimary.setBackgroundColor(systemAccentColor())
                viewColorSurface.setBackgroundColor(themeColor(android.R.attr.colorBackground))
            }
            "palette_midnight" -> {
                viewColorPrimary.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.midnight_accent))
                viewColorSurface.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.midnight_blue))
            }
            "palette_slate" -> {
                viewColorPrimary.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.slate_accent))
                viewColorSurface.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.slate_dark))
            }
            "palette_forest" -> {
                viewColorPrimary.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.forest_accent))
                viewColorSurface.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.forest_dark))
            }
            "palette_charcoal" -> {
                viewColorPrimary.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.charcoal_accent))
                viewColorSurface.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.charcoal_dark))
            }
            "palette_royal" -> {
                viewColorPrimary.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.royal_accent))
                viewColorSurface.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.royal_dark))
            }
        }
    }

    /** The phone's accent when it has one, never the fixed Material purple. */
    private fun systemAccentColor(): Int {
        val fallback = themeColor(androidx.appcompat.R.attr.colorPrimary)
        val resolved = runCatching {
            val wrapped = DynamicColors.wrapContextIfAvailable(requireContext())
            val value = TypedValue()
            val found = wrapped.theme.resolveAttribute(
                androidx.appcompat.R.attr.colorPrimary, value, true,
            )
            if (found && value.type >= TypedValue.TYPE_FIRST_COLOR_INT) value.data else null
        }.getOrNull()
        return PaletteSwatch.accentOf(resolved, fallback)
    }
}
