package com.music.myusiq.ui

import android.os.Bundle
import android.util.TypedValue
import android.view.View
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.color.DynamicColors
import com.music.myusiq.R
import com.music.myusiq.databinding.FragmentSetupPersonalizeBinding
import com.music.myusiq.databinding.ItemPaletteOptionBinding
import com.music.myusiq.utils.PaletteSwatch

class SetupPersonalizeFragment : Fragment(R.layout.fragment_setup_personalize) {
    private var _binding: FragmentSetupPersonalizeBinding? = null
    private val binding get() = _binding!!
    
    private var selectedTheme = "system"
    private var selectedPalette = "system_colors"

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        _binding = FragmentSetupPersonalizeBinding.bind(view)

        (activity as? SetupActivity)?.let { setupAct ->
            selectedPalette = setupAct.getChosenPalette()
            selectedTheme = setupAct.getChosenThemeMode()
        }

        initThemeToggle()
        initPaletteOptions()
        updatePaletteSelection()
    }

    private fun initThemeToggle() {
        when (selectedTheme) {
            "light" -> binding.toggleGroupTheme.check(R.id.btnLightTheme)
            "dark" -> binding.toggleGroupTheme.check(R.id.btnDarkTheme)
            else -> binding.toggleGroupTheme.check(R.id.btnSystemTheme)
        }

        binding.toggleGroupTheme.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                selectedTheme = when (checkedId) {
                    R.id.btnLightTheme -> "light"
                    R.id.btnDarkTheme -> "dark"
                    else -> "system"
                }
                applyTheme()
                (activity as? SetupActivity)?.onThemeChanged(selectedTheme)
            }
        }
    }

    private fun applyTheme() {
        val mode = when (selectedTheme) {
            "light" -> AppCompatDelegate.MODE_NIGHT_NO
            "dark" -> AppCompatDelegate.MODE_NIGHT_YES
            else -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        AppCompatDelegate.setDefaultNightMode(mode)
    }

    private fun initPaletteOptions() {
        setupPaletteItem(binding.paletteDefault, "system_colors", getString(R.string.system_default))
        setupPaletteItem(binding.paletteMidnight, "palette_midnight", getString(R.string.midnight_pro))
        setupPaletteItem(binding.paletteSlate, "palette_slate", getString(R.string.slate_blue))
        setupPaletteItem(binding.paletteForest, "palette_forest", getString(R.string.forest_luxury))
        setupPaletteItem(binding.paletteCharcoal, "palette_charcoal", getString(R.string.charcoal_gold))
        setupPaletteItem(binding.paletteRoyal, "palette_royal", getString(R.string.royal_purple))
        
        updatePaletteSelection()
    }

    private fun setupPaletteItem(itemBinding: ItemPaletteOptionBinding, paletteId: String, name: String) {
        itemBinding.tvPaletteName.text = name

        val ctx = requireContext()
        val accent: Int
        val surface: Int
        when (paletteId) {
            "system_colors" -> {
                // The phone's own accent and the current theme background, so
                // the default swatch never shows the fixed Material purple.
                accent = systemAccentColor()
                surface = themeColor(ctx, android.R.attr.colorBackground)
            }
            "palette_midnight" -> {
                accent = ContextCompat.getColor(ctx, R.color.midnight_accent)
                surface = ContextCompat.getColor(ctx, R.color.midnight_blue)
            }
            "palette_slate" -> {
                accent = ContextCompat.getColor(ctx, R.color.slate_accent)
                surface = ContextCompat.getColor(ctx, R.color.slate_dark)
            }
            "palette_forest" -> {
                accent = ContextCompat.getColor(ctx, R.color.forest_accent)
                surface = ContextCompat.getColor(ctx, R.color.forest_dark)
            }
            "palette_charcoal" -> {
                accent = ContextCompat.getColor(ctx, R.color.charcoal_accent)
                surface = ContextCompat.getColor(ctx, R.color.charcoal_dark)
            }
            "palette_royal" -> {
                accent = ContextCompat.getColor(ctx, R.color.royal_accent)
                surface = ContextCompat.getColor(ctx, R.color.royal_dark)
            }
            else -> {
                accent = themeColor(ctx, androidx.appcompat.R.attr.colorPrimary)
                surface = themeColor(ctx, android.R.attr.colorBackground)
            }
        }
        itemBinding.viewColorPrimary.setBackgroundColor(accent)
        itemBinding.viewColorSurface.setBackgroundColor(surface)

        itemBinding.root.setOnClickListener {
            selectedPalette = paletteId
            updatePaletteSelection()
            (activity as? SetupActivity)?.onPaletteChanged(selectedPalette)
        }
    }

    /**
     * The accent of the System colours swatch is the phone's own accent when it
     * has one, so the card no longer shows a fixed purple.
     */
    private fun systemAccentColor(): Int {
        val fallback = themeColor(requireContext(), androidx.appcompat.R.attr.colorPrimary)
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

    /** One colour of the theme that is applied now, so a palette keeps its own border. */
    private fun themeColor(context: android.content.Context, attr: Int): Int {
        val value = android.util.TypedValue()
        context.theme.resolveAttribute(attr, value, true)
        return value.data
    }

    private fun updatePaletteSelection() {
        val ctx = requireContext()
        val palettes = listOf(
            binding.paletteDefault to "system_colors",
            binding.paletteMidnight to "palette_midnight",
            binding.paletteSlate to "palette_slate",
            binding.paletteForest to "palette_forest",
            binding.paletteCharcoal to "palette_charcoal",
            binding.paletteRoyal to "palette_royal",
        )

        palettes.forEach { (item, id) ->
            val isSelected = id == selectedPalette
            item.cardCheckBadge.visibility = if (isSelected) View.VISIBLE else View.GONE
            item.root.strokeWidth = if (isSelected) 6 else 2
            item.root.strokeColor = if (isSelected) {
                themeColor(ctx, androidx.appcompat.R.attr.colorPrimary)
            } else {
                themeColor(ctx, com.google.android.material.R.attr.colorOutline)
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
