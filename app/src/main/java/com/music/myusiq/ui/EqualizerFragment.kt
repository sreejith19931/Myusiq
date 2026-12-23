package com.music.myusiq.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.gridlayout.widget.GridLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.chip.Chip
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.music.myusiq.service.EqualizerManager
import com.music.myusiq.service.FftEngineManager
import com.music.myusiq.utils.ThemeUtils
import com.music.myusiq.ui.components.EqualizerSpectrumView
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.R

class EqualizerFragment : Fragment(R.layout.fragment_equalizer) {

    private val viewModel: PlaybackViewModel by activityViewModels()
    private var glPresetContainer: GridLayout? = null
    private var llBandsContainer: LinearLayout? = null
    private var switchEqualizer: MaterialSwitch? = null
    private var tvActiveEqPreset: TextView? = null
    private var spinnerDeviceProfile: MaterialAutoCompleteTextView? = null
    private var llCustomSlidersWrapper: LinearLayout? = null
    private var equalizerSpectrumView: EqualizerSpectrumView? = null
    private var fftEngineManager: FftEngineManager? = null

    private val profiles: Array<String> by lazy {
        arrayOf(
            getString(R.string.i18n_profile_device_speaker),
            getString(R.string.i18n_profile_wired_headphones),
            getString(R.string.i18n_profile_bluetooth_audio),
        )
    }

    private val peqImportLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val appContext = context?.applicationContext ?: return@registerForActivityResult
        if (view == null) return@registerForActivityResult
        viewLifecycleOwner.lifecycleScope.launch {
            val bands = withContext(Dispatchers.IO) {
                try {
                    val csv = appContext.contentResolver.openInputStream(uri)
                        ?.bufferedReader()
                        ?.use { it.readText() }
                    if (csv.isNullOrBlank()) {
                        null
                    } else {
                        com.music.myusiq.audio.ParametricEqStore.parseAutoEqCsv(csv)
                    }
                } catch (_: Exception) {
                    null
                }
            }
            if (bands == null || bands.first.isEmpty()) {
                android.widget.Toast.makeText(
                    appContext,
                    R.string.peq_import_fail,
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            com.music.myusiq.audio.ParametricEqStore.setBands(appContext, bands.first, bands.second)
            com.music.myusiq.audio.ParametricEqStore.setEnabled(appContext, true)
            android.widget.Toast.makeText(
                appContext,
                appContext.getString(
                    R.string.peq_import_ok,
                    bands.first.size,
                    formatDb(bands.second),
                ),
                android.widget.Toast.LENGTH_SHORT,
            ).show()
            if (view == null || !isAdded) return@launch
            view?.findViewById<MaterialSwitch>(R.id.switchPeq)?.isChecked = true
            refreshPeqUi()
        }
    }

    private fun formatDb(value: Double): String =
        String.format(java.util.Locale.US, "%.1f", value)

    private fun rebuildPeqBands() {
        val container = view?.findViewById<LinearLayout>(R.id.llPeqBands) ?: return
        val ctx = context ?: return
        container.removeAllViews()
        val bands = com.music.myusiq.audio.ParametricEqStore.bands
        bands.forEachIndexed { index, band ->
            container.addView(buildPeqBandRow(ctx, index, band))
        }
        updatePeqSummary()
    }

    private fun refreshPeqCurve() {
        view?.findViewById<com.music.myusiq.ui.components.PeqResponseView>(R.id.peqResponseView)?.refresh()
    }

    /** Redraws the parametric controls after the device route changes. */
    private fun refreshPeqUi() {
        val ctx = context ?: return
        view?.findViewById<MaterialSwitch>(R.id.switchPeq)?.isChecked =
            com.music.myusiq.audio.ParametricEqStore.enabled
        val preamp = com.music.myusiq.audio.ParametricEqStore.preampDb
        view?.findViewById<com.google.android.material.slider.Slider>(R.id.sliderPeqPreamp)?.value =
            com.music.myusiq.audio.ParametricEqStore.snapPreamp(preamp).toFloat()
        view?.findViewById<TextView>(R.id.tvPeqPreamp)?.text =
            String.format(java.util.Locale.US, "%+.1f dB", preamp)
        rebuildPeqBands()
    }

    private fun updatePeqSummary() {
        val tv = view?.findViewById<TextView>(R.id.tvPeqSummary) ?: return
        val bands = com.music.myusiq.audio.ParametricEqStore.bands
        tv.text = when {
            bands.isEmpty() -> getString(R.string.peq_summary_empty)
            !com.music.myusiq.audio.ParametricEqStore.enabled ->
                resources.getQuantityString(
                    R.plurals.peq_summary_off_bands, bands.size, bands.size
                )
            bands.size == 1 -> getString(R.string.peq_summary_one, formatDb(com.music.myusiq.audio.ParametricEqStore.preampDb))
            else -> getString(R.string.peq_summary, bands.size, formatDb(com.music.myusiq.audio.ParametricEqStore.preampDb))
        }
        refreshPeqCurve()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    @SuppressLint("SetTextI18n")
    private fun buildPeqBandRow(ctx: Context, index: Int, band: com.music.myusiq.audio.ParametricEqStore.Band): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        var currentBand = band

        fun commitBand(update: (com.music.myusiq.audio.ParametricEqStore.Band) -> com.music.myusiq.audio.ParametricEqStore.Band) {
            currentBand = update(currentBand)
            com.music.myusiq.audio.ParametricEqStore.bands.toMutableList().apply {
                if (index < size) this[index] = currentBand
                com.music.myusiq.audio.ParametricEqStore.setBands(ctx, this)
            }
            updatePeqSummary()
        }

        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Frequency presets (octave series) offered as a dropdown; typing a custom
        // value still works.
        val freqPresets = arrayOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")
        val freqInput = com.google.android.material.textfield.MaterialAutoCompleteTextView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(110), LinearLayout.LayoutParams.WRAP_CONTENT)
            hint = getString(R.string.peq_band_freq_hint)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(formatFrequency(band.freqHz))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setSimpleItems(freqPresets)
            setOnItemClickListener { _, _, position, _ ->
                setText(expandFreqPreset(freqPresets[position]))
                val parsed = text?.toString()?.toDoubleOrNull() ?: currentBand.freqHz
                commitBand { it.copy(freqHz = parsed.coerceIn(10.0, 24000.0)) }
            }
        }
        header.addView(freqInput)

        val gainText = TextView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) }
            text = String.format(java.util.Locale.US, "%+.1f dB", band.gainDb)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        header.addView(gainText)

        val delete = androidx.appcompat.widget.AppCompatImageButton(ctx).apply {
            setImageResource(R.drawable.ic_remove)
            setBackgroundResource(android.R.color.transparent)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = getString(R.string.peq_remove_band)
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }
        header.addView(delete)
        row.addView(header)

        val freq = { f: Double -> com.music.myusiq.audio.ParametricEqStore.sanitizeFrequency(f) }
        freqInput.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                val parsed = freqInput.text?.toString()?.toDoubleOrNull() ?: currentBand.freqHz
                commitBand { it.copy(freqHz = freq(parsed)) }
                // Show the value that was really saved, not the rejected text.
                freqInput.setText(formatFrequency(currentBand.freqHz))
            }
        }

        fun labeledSliderRow(
            label: String,
            slider: com.google.android.material.slider.Slider,
            valueText: TextView? = null,
        ): View {
            val line = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, 0)
            }
            line.addView(TextView(ctx).apply {
                text = label
                textSize = 12f
                setTextColor(ThemeUtils.getThemeColor(ctx, com.google.android.material.R.attr.colorOnSurfaceVariant))
                layoutParams = LinearLayout.LayoutParams(dp(46), LinearLayout.LayoutParams.WRAP_CONTENT)
            })
            slider.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            line.addView(slider)
            valueText?.let {
                it.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(4) }
                it.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                line.addView(it)
            }
            return line
        }

        val gainLabel = ctx.getString(R.string.a11y_peq_gain)
        val gainSlider = com.google.android.material.slider.Slider(ctx).apply {
            valueFrom = com.music.myusiq.audio.ParametricEqStore.MIN_GAIN_DB.toFloat()
            valueTo = com.music.myusiq.audio.ParametricEqStore.MAX_GAIN_DB.toFloat()
            stepSize = com.music.myusiq.audio.ParametricEqStore.GAIN_STEP_DB.toFloat()
            value = com.music.myusiq.audio.ParametricEqStore.snapGain(band.gainDb).toFloat()
            contentDescription = com.music.myusiq.utils.SeekAccessibility.sliderValue(
                gainLabel,
                String.format(java.util.Locale.US, "%+.1f dB", value),
            )
            addOnChangeListener { _, value, fromUser ->
                if (!fromUser) return@addOnChangeListener
                gainText.text = String.format(java.util.Locale.US, "%+.1f dB", value)
                contentDescription = com.music.myusiq.utils.SeekAccessibility.sliderValue(
                    gainLabel,
                    String.format(java.util.Locale.US, "%+.1f dB", value),
                )
                commitBand { it.copy(gainDb = value.toDouble()) }
            }
        }
        row.addView(labeledSliderRow(ctx.getString(R.string.peq_gain_label), gainSlider))

        val initialQ = com.music.myusiq.audio.ParametricEqStore.snapQ(band.q)
        val qText = TextView(ctx).apply {
            text = String.format(java.util.Locale.US, "%.1f", initialQ)
        }
        val qLabel = ctx.getString(R.string.a11y_peq_q)
        val qSlider = com.google.android.material.slider.Slider(ctx).apply {
            valueFrom = com.music.myusiq.audio.ParametricEqStore.MIN_Q.toFloat()
            valueTo = com.music.myusiq.audio.ParametricEqStore.MAX_Q.toFloat()
            stepSize = com.music.myusiq.audio.ParametricEqStore.Q_STEP.toFloat()
            value = com.music.myusiq.audio.ParametricEqStore.snapQ(band.q).toFloat()
            contentDescription = com.music.myusiq.utils.SeekAccessibility.sliderValue(
                qLabel,
                String.format(java.util.Locale.US, "%.1f", value),
            )
            addOnChangeListener { _, value, fromUser ->
                if (!fromUser) return@addOnChangeListener
                val text = String.format(java.util.Locale.US, "%.1f", value)
                qText.text = text
                contentDescription = com.music.myusiq.utils.SeekAccessibility.sliderValue(qLabel, text)
                commitBand { it.copy(q = value.toDouble()) }
            }
        }
        row.addView(labeledSliderRow(ctx.getString(R.string.peq_q_label), qSlider, qText))

        delete.setOnClickListener {
            val list = com.music.myusiq.audio.ParametricEqStore.bands.toMutableList()
            if (index < list.size) list.removeAt(index)
            com.music.myusiq.audio.ParametricEqStore.setBands(ctx, list)
            rebuildPeqBands()
        }

        return row
    }

    private fun expandFreqPreset(preset: String): String = when (preset) {
        "1k" -> "1000"
        "2k" -> "2000"
        "4k" -> "4000"
        "8k" -> "8000"
        "16k" -> "16000"
        else -> preset
    }

    private fun formatFrequency(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString()
        else String.format(java.util.Locale.US, "%.1f", value)

    @SuppressLint("ClickableViewAccessibility")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        equalizerSpectrumView = view.findViewById(R.id.equalizerSpectrumView)
        glPresetContainer = view.findViewById(R.id.glPresetContainer)
        llCustomSlidersWrapper = view.findViewById(R.id.llCustomSlidersWrapper)
        llBandsContainer = view.findViewById(R.id.llBandsContainer)
        switchEqualizer = view.findViewById(R.id.switchEqualizer)
        tvActiveEqPreset = view.findViewById(R.id.tvActiveEqPreset)
        spinnerDeviceProfile = view.findViewById(R.id.spinnerDeviceProfile)

        val context = context ?: return
        val safeAppContext = context.applicationContext
        val adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, profiles)
        spinnerDeviceProfile?.setAdapter(adapter)

        fftEngineManager = FftEngineManager(safeAppContext) { fft ->
            equalizerSpectrumView?.updateFftData(fft)
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.audioSessionId.collectLatest { id ->
                        if (id != -1) {
                            fftEngineManager?.attachToSession(id)
                        }
                    }
                }
                launch {
                    EqualizerManager.isEqualizerEnabled.collect { isEnabled ->
                        switchEqualizer?.let {
                            if (it.isChecked != isEnabled) {
                                it.isChecked = isEnabled
                            }
                        }
                        equalizerSpectrumView?.setEqEnabled(isEnabled)
                        togglePresetContainerState(isEnabled)
                    }
                }
                launch {
                    EqualizerManager.activeHardwareRoute.collect { activeRouteIndex ->
                        if (activeRouteIndex in profiles.indices) {
                            spinnerDeviceProfile?.setText(profiles[activeRouteIndex], false)
                            EqualizerManager.switchProfile(safeAppContext, activeRouteIndex)
                            buildPresetInterfaceList()
                            refreshPeqUi()
                        }
                    }
                }
            }
        }

        switchEqualizer?.setOnCheckedChangeListener { _, isChecked ->
            EqualizerManager.toggleEqualizer(safeAppContext, isChecked)
            equalizerSpectrumView?.setEqEnabled(isChecked)
        }

        // Reverb Logic
        val toggleReverb = view.findViewById<MaterialButtonToggleGroup>(R.id.toggleReverb)
        when (com.music.myusiq.utils.MyusiqPrefs.reverbPreset(requireContext(), 0)) {
            0 -> toggleReverb.check(R.id.btnReverbNone)
            2 -> toggleReverb.check(R.id.btnReverbRoom)
            5 -> toggleReverb.check(R.id.btnReverbHall)
            6 -> toggleReverb.check(R.id.btnReverbPlate)
        }

        toggleReverb.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                val preset = when (checkedId) {
                    R.id.btnReverbRoom -> 2
                    R.id.btnReverbHall -> 5
                    R.id.btnReverbPlate -> 6
                    else -> 0
                }
                com.music.myusiq.utils.MyusiqPrefs.setReverbPreset(requireContext(), preset)
                viewModel.setReverbPreset(preset)
                if (preset > 0 && switchEqualizer?.isChecked == false) {
                    switchEqualizer?.isChecked = true
                }
                EqualizerManager.setPresetReverb(safeAppContext, preset.toShort())
            }
        }

        val sbBassBoost = view.findViewById<SeekBar>(R.id.sbBassBoost)
        val tvBassValue = view.findViewById<TextView>(R.id.tvBassValue)
        val sbVirtualizer = view.findViewById<SeekBar>(R.id.sbVirtualizer)
        val tvVirtualizerValue = view.findViewById<TextView>(R.id.tvVirtualizerValue)
        val bassLabel = getString(R.string.a11y_bass_boost_slider)
        val virtualizerLabel = getString(R.string.a11y_virtualizer_slider)
        sbBassBoost?.contentDescription = com.music.myusiq.utils.SeekAccessibility.sliderValue(bassLabel, "0%")
        sbVirtualizer?.contentDescription = com.music.myusiq.utils.SeekAccessibility.sliderValue(virtualizerLabel, "0%")

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    EqualizerManager.bassBoostStrength.collect { strength ->
                        val percent = (strength.toInt() * 100 / 1000)
                        tvBassValue?.text = "$percent%"
                        sbBassBoost?.contentDescription = com.music.myusiq.utils.SeekAccessibility.sliderValue(bassLabel, "$percent%")
                        if (sbBassBoost?.progress != strength.toInt()) {
                            sbBassBoost?.progress = strength.toInt()
                        }
                    }
                }
                launch {
                    EqualizerManager.virtualizerStrength.collect { strength ->
                        val percent = (strength.toInt() * 100 / 1000)
                        tvVirtualizerValue?.text = "$percent%"
                        sbVirtualizer?.contentDescription = com.music.myusiq.utils.SeekAccessibility.sliderValue(virtualizerLabel, "$percent%")
                        if (sbVirtualizer?.progress != strength.toInt()) {
                            sbVirtualizer?.progress = strength.toInt()
                        }
                    }
                }
            }
        }

        sbBassBoost?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    tvBassValue?.text = "${progress * 100 / 1000}%"
                    seekBar?.contentDescription = com.music.myusiq.utils.SeekAccessibility.sliderPercent(
                        bassLabel, progress, seekBar.max,
                    )
                    if (progress > 0 && switchEqualizer?.isChecked == false) {
                        switchEqualizer?.isChecked = true
                    }
                    EqualizerManager.setBassBoostStrength(safeAppContext, progress.toShort())
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        sbVirtualizer?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    tvVirtualizerValue?.text = "${progress * 100 / 1000}%"
                    seekBar?.contentDescription = com.music.myusiq.utils.SeekAccessibility.sliderPercent(
                        virtualizerLabel, progress, seekBar.max,
                    )
                    if (progress > 0 && switchEqualizer?.isChecked == false) {
                        switchEqualizer?.isChecked = true
                    }
                    EqualizerManager.setVirtualizerStrength(safeAppContext, progress.toShort())
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        spinnerDeviceProfile?.setOnItemClickListener { _, _, position, _ ->
            EqualizerManager.switchProfile(safeAppContext, position)
            buildPresetInterfaceList()
            refreshPeqUi()
        }
        buildPresetInterfaceList()

        view.findViewById<MaterialButton>(R.id.btnExportEqPreset)?.setOnClickListener {
            try {
                val numBands = EqualizerManager.getNumberOfBands().toInt()
                val bands = mutableMapOf<Int, Short>()
                for (i in 0 until numBands) {
                    bands[i] = EqualizerManager.getBandLevel(i.toShort())
                }
                val presetJson = com.music.myusiq.utils.EqualizerPresetJson.build(
                    profileName = spinnerDeviceProfile?.text?.toString()
                        ?: getString(R.string.eq_preset_custom),
                    bands = bands,
                    bassBoost = EqualizerManager.bassBoostStrength.value.toInt(),
                    virtualizer = EqualizerManager.virtualizerStrength.value.toInt(),
                )

                val file = File(requireContext().cacheDir, "myusiq_eq_preset_${System.currentTimeMillis()}.json")
                file.writeText(presetJson)

                val uri = androidx.core.content.FileProvider.getUriForFile(requireContext(), "${requireContext().packageName}.fileprovider", file)
                val shareIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(android.content.Intent.createChooser(shareIntent, getString(R.string.i18n_share_equalizer_preset)))
            } catch (e: Exception) {
                android.widget.Toast.makeText(context, context.getString(R.string.i18n_export_failed, e.message ?: ""), android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        // ---- Parametric EQ ----
        val switchPeq = view.findViewById<MaterialSwitch>(R.id.switchPeq)
        switchPeq.isChecked = com.music.myusiq.audio.ParametricEqStore.enabled
        switchPeq.setOnCheckedChangeListener { _, isChecked ->
            com.music.myusiq.audio.ParametricEqStore.setEnabled(requireContext(), isChecked)
            updatePeqSummary()
        }

        // Quick-shape presets: tap replaces the band chain, applies a safety preamp
        // matching the total boost, and turns the EQ on so the effect is audible.
        val presetBands: Map<String, Pair<List<com.music.myusiq.audio.ParametricEqStore.Band>, Double>> = mapOf(
            getString(R.string.peq_preset_bass) to Pair(
                listOf(
                    com.music.myusiq.audio.ParametricEqStore.Band(90.0, 5.5, 0.9),
                    com.music.myusiq.audio.ParametricEqStore.Band(250.0, 2.0, 1.1)
                ), -3.0
            ),
            getString(R.string.peq_preset_vocal) to Pair(
                listOf(
                    com.music.myusiq.audio.ParametricEqStore.Band(250.0, -2.0, 1.0),
                    com.music.myusiq.audio.ParametricEqStore.Band(3000.0, 3.0, 1.4)
                ), -2.0
            ),
            getString(R.string.peq_preset_bright) to Pair(
                listOf(
                    com.music.myusiq.audio.ParametricEqStore.Band(4000.0, 2.0, 1.4),
                    com.music.myusiq.audio.ParametricEqStore.Band(9000.0, 4.0, 1.2)
                ), -2.5
            ),
            getString(R.string.peq_preset_warm) to Pair(
                listOf(
                    com.music.myusiq.audio.ParametricEqStore.Band(150.0, 3.5, 0.9),
                    com.music.myusiq.audio.ParametricEqStore.Band(4000.0, -2.0, 1.2)
                ), -1.5
            )
        )
        view.findViewById<LinearLayout>(R.id.llPeqPresets)?.let { ll ->
            for (i in 0 until ll.childCount) {
                val chip = ll.getChildAt(i)
                chip.setOnClickListener { v ->
                    val preset = presetBands[(v as? com.google.android.material.chip.Chip)?.text?.toString()] ?: return@setOnClickListener
                    val ctx = requireContext()
                    com.music.myusiq.audio.ParametricEqStore.setBands(ctx, preset.first, preset.second)
                    com.music.myusiq.audio.ParametricEqStore.setEnabled(ctx, true)
                    switchPeq.isChecked = true
                    view.findViewById<com.google.android.material.slider.Slider>(R.id.sliderPeqPreamp)?.value =
                        preset.second.toFloat().coerceIn(-12f, 12f)
                    view.findViewById<TextView>(R.id.tvPeqPreamp)?.text =
                        String.format(java.util.Locale.US, "%+.1f dB", preset.second)
                    rebuildPeqBands()
                }
            }
        }

        // Manual preamp control (e.g. after hand-tuning loud bands).
        view.findViewById<com.google.android.material.slider.Slider>(R.id.sliderPeqPreamp)?.apply {
            val preampLabel = getString(R.string.a11y_peq_preamp)
            value = com.music.myusiq.audio.ParametricEqStore.snapPreamp(
                com.music.myusiq.audio.ParametricEqStore.preampDb
            ).toFloat().coerceIn(valueFrom, valueTo)
            contentDescription = com.music.myusiq.utils.SeekAccessibility.sliderValue(
                preampLabel,
                String.format(java.util.Locale.US, "%+.1f dB", value),
            )
            addOnChangeListener { _, value, fromUser ->
                if (!fromUser) return@addOnChangeListener
                view.findViewById<TextView>(R.id.tvPeqPreamp)?.text =
                    String.format(java.util.Locale.US, "%+.1f dB", value)
                contentDescription = com.music.myusiq.utils.SeekAccessibility.sliderValue(
                    preampLabel,
                    String.format(java.util.Locale.US, "%+.1f dB", value),
                )
                com.music.myusiq.audio.ParametricEqStore.setPreamp(requireContext(), value.toDouble())
                updatePeqSummary()
            }
            view.findViewById<TextView>(R.id.tvPeqPreamp)?.text =
                String.format(java.util.Locale.US, "%+.1f dB", value)
        }

        view.findViewById<MaterialButton>(R.id.btnPeqImport)?.setOnClickListener {
            peqImportLauncher.launch(arrayOf("text/*", "text/csv", "application/csv", "text/plain"))
        }
        view.findViewById<MaterialButton>(R.id.btnPeqAddBand)?.setOnClickListener {
            val bands = com.music.myusiq.audio.ParametricEqStore.bands
            if (bands.size >= 16) {
                android.widget.Toast.makeText(requireContext(), R.string.peq_band_limit, android.widget.Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val newBand = com.music.myusiq.audio.ParametricEqStore.Band(1000.0, 0.0, 1.4)
            com.music.myusiq.audio.ParametricEqStore.setBands(requireContext(), bands + newBand)
            rebuildPeqBands()
        }
        view.findViewById<MaterialButton>(R.id.btnPeqClear)?.setOnClickListener {
            com.music.myusiq.audio.ParametricEqStore.setBands(requireContext(), emptyList(), 0.0)
            com.music.myusiq.audio.ParametricEqStore.setEnabled(requireContext(), false)
            switchPeq.isChecked = false
            rebuildPeqBands()
        }
        rebuildPeqBands()

        context?.let { ctx ->
            com.music.myusiq.utils.PageGuideManager.showGuideIfNeeded(
                ctx,
                pageKey = "equalizer",
                pageTitle = ctx.getString(R.string.i18n_guide_equalizer_title),
                headerIconRes = R.drawable.ic_equalizer,
                features = listOf(
                    com.music.myusiq.utils.GuideFeatureItem(R.drawable.ic_equalizer, ctx.getString(R.string.i18n_guide_equalizer_f1_title), ctx.getString(R.string.i18n_guide_equalizer_f1_body)),
                    com.music.myusiq.utils.GuideFeatureItem(R.drawable.ic_speed, ctx.getString(R.string.i18n_guide_equalizer_f2_title), ctx.getString(R.string.i18n_guide_equalizer_f2_body)),
                    com.music.myusiq.utils.GuideFeatureItem(R.drawable.ic_volume_up, ctx.getString(R.string.i18n_guide_equalizer_f3_title), ctx.getString(R.string.i18n_guide_equalizer_f3_body))
                )
            )
        }

        view.bindSwitchRows()
    }

    private fun updateSpectrumCurve() {
        val numBands = EqualizerManager.getNumberOfBands().toInt()
        val gains = ShortArray(numBands)
        for (i in 0 until numBands) {
            gains[i] = EqualizerManager.getBandLevel(i.toShort())
        }
        equalizerSpectrumView?.setBandLevels(gains)
    }

    private fun presetDisplayName(presetKey: String): String =
        if (presetKey == CUSTOM_PRESET_KEY) getString(R.string.eq_preset_custom) else presetKey

    @SuppressLint("UseKtx")
    private fun buildPresetInterfaceList() {
        val container = glPresetContainer ?: return
        container.removeAllViews()
        val safeContext = context ?: return
        val safeAppContext = safeContext.applicationContext
        val currentlySavedPreset = EqualizerManager.getActivePresetForProfile(safeAppContext)
        tvActiveEqPreset?.text = getString(
            R.string.eq_active_preset,
            presetDisplayName(currentlySavedPreset),
        )
        val allPresets = EqualizerManager.getAllPresets(safeAppContext)

        for (presetName in allPresets.keys) {
            // presetName stays the stable key; only the label is localised.
            val chip = Chip(safeContext).apply {
                text = presetDisplayName(presetName)
                tag = presetName
                val typedValue = TypedValue()
                safeContext.theme.resolveAttribute(com.google.android.material.R.attr.textAppearanceLabelLarge, typedValue, true)
                if (typedValue.resourceId != 0) {
                    setTextAppearance(typedValue.resourceId)
                } else {
                    setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
                }
                isCheckable = true
                isChecked = (presetName == currentlySavedPreset)
                gravity = Gravity.CENTER
                setOnClickListener { view ->
                    val clickedChip = view as Chip
                    for (i in 0 until container.childCount) {
                        val child = container.getChildAt(i) as? Chip
                        child?.isChecked = false
                    }
                    clickedChip.isChecked = true

                    if (presetName == CUSTOM_PRESET_KEY) {
                        val activeSelection = profiles.indexOf(spinnerDeviceProfile?.text?.toString()).coerceAtLeast(0)
                        EqualizerManager.saveCustomPresetSelection(safeAppContext, activeSelection)
                        handleCustomSlidersVisibility(showSliders = true)
                    } else {
                        EqualizerManager.applyPresetToHardware(safeAppContext, presetName)
                        handleCustomSlidersVisibility(showSliders = false)
                    }
                    tvActiveEqPreset?.text = getString(
                        R.string.eq_active_preset,
                        presetDisplayName(presetName),
                    )
                    updateSpectrumCurve()
                }
            }

            val params = GridLayout.LayoutParams().apply {
                rowSpec = GridLayout.spec(GridLayout.UNDEFINED)
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                setMargins(6, 6, 6, 6)
                width = 0
            }

            chip.layoutParams = params
            container.addView(chip)
        }

        updateSpectrumCurve()
        handleCustomSlidersVisibility(currentlySavedPreset == CUSTOM_PRESET_KEY)
        switchEqualizer?.let { togglePresetContainerState(it.isChecked) }
    }

    private fun handleCustomSlidersVisibility(showSliders: Boolean) {
        llCustomSlidersWrapper?.visibility = if (showSliders) View.VISIBLE else View.GONE
        if (showSliders) {
            buildVerticalSliders()
        }
    }

    private fun buildVerticalSliders() {
        val bandsContainer = llBandsContainer ?: return
        bandsContainer.removeAllViews()

        val numBands = EqualizerManager.getNumberOfBands().toInt()
        val range = EqualizerManager.getBandLevelRange()

        if (numBands <= 0) return

        val minLevel = range[0].toInt()
        val maxLevel = range[1].toInt()
        val safeContext = context ?: return
        val safeAppContext = safeContext.applicationContext
        val inflater = LayoutInflater.from(safeContext)

        for (band in 0 until numBands) {
            val bandIndex = band.toShort()
            val centerFreq = EqualizerManager.getCenterFrequency(bandIndex)

            val freqLabel = if (centerFreq >= 1000000) {
                "${centerFreq / 1000000} kHz"
            } else {
                "${centerFreq / 1000} Hz"
            }

            val rowView = inflater.inflate(R.layout.item_equalizer_slider, bandsContainer, false)
            val tvLabel = rowView.findViewById<TextView>(R.id.tvBandLabel)
            val tvGain = rowView.findViewById<TextView>(R.id.tvBandGain)
            val seekBar = rowView.findViewById<SeekBar>(R.id.sbBandSlider)

            val currentBandLevel = EqualizerManager.getBandLevel(bandIndex).toInt()
            val targetProgress = currentBandLevel - minLevel
            tvLabel.text = freqLabel

            val dbVal = currentBandLevel / 100f
            tvGain?.text = if (dbVal > 0) "+%.1f dB".format(dbVal) else "%.1f dB".format(dbVal)
            seekBar.contentDescription = getString(
                R.string.a11y_eq_band, freqLabel, tvGain?.text ?: "",
            )

            seekBar.max = maxLevel - minLevel

            android.animation.ObjectAnimator.ofInt(seekBar, "progress", 0, targetProgress).apply {
                duration = 300
                start()
            }

            seekBar.setOnSeekBarChangeListener(
                object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            if (switchEqualizer?.isChecked == false) {
                                switchEqualizer?.isChecked = true
                            }
                            val finalLevel = (progress + minLevel).toShort()
                            val gainDb = finalLevel / 100f
                            val gainText = if (gainDb > 0) "+%.1f dB".format(gainDb) else "%.1f dB".format(gainDb)
                            tvGain?.text = gainText
                            sb?.contentDescription = getString(R.string.a11y_eq_band, freqLabel, gainText)

                            EqualizerManager.setBandLevel(safeAppContext, bandIndex, finalLevel)
                            updateSpectrumCurve()
                        }
                    }

                    override fun onStartTrackingTouch(sb: SeekBar?) {}

                    override fun onStopTrackingTouch(sb: SeekBar?) {
                        val activeSelection =
                            profiles.indexOf(spinnerDeviceProfile?.text?.toString()).coerceAtLeast(0)
                        EqualizerManager.saveCustomPresetSelection(safeAppContext, activeSelection)

                        val container = glPresetContainer ?: return
                        for (i in 0 until container.childCount) {
                            val child = container.getChildAt(i) as? Chip
                            child?.isChecked = child?.tag == CUSTOM_PRESET_KEY
                        }
                        tvActiveEqPreset?.text = getString(
                            R.string.eq_active_preset,
                            getString(R.string.eq_preset_custom),
                        )
                    }
                },
            )

            bandsContainer.addView(rowView)
        }
    }

    private fun togglePresetContainerState(isEnabled: Boolean) {
        glPresetContainer?.isEnabled = isEnabled
        llCustomSlidersWrapper?.isEnabled = isEnabled

        glPresetContainer?.let { container ->
            for (i in 0 until container.childCount) {
                val child = container.getChildAt(i)
                child.isEnabled = isEnabled
                (child as? Chip)?.let { chip ->
                    stylePresetChip(chip, isEnabled)
                }
            }
        }

        llBandsContainer?.let { bandsContainer ->
            for (i in 0 until bandsContainer.childCount) {
                val child = bandsContainer.getChildAt(i)
                child.findViewById<SeekBar>(R.id.sbBandSlider)?.isEnabled = isEnabled
                child.alpha = if (isEnabled) 1.0f else 0.8f
            }
        }
    }

    /**
     * Disabled chips keep full-opacity text and a visible container instead of
     * the Material 38% disabled fade, which made labels unreadable when the
     * Master Equalizer was off.
     */
    private fun stylePresetChip(chip: Chip, enabled: Boolean) {
        val ctx = context ?: return
        val onSurfaceVariant = MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorOnSurfaceVariant,
            Color.GRAY,
        )
        val secondaryContainer = MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorSecondaryContainer,
            Color.LTGRAY,
        )
        val onSecondaryContainer = MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorOnSecondaryContainer,
            Color.BLACK,
        )
        val outline = MaterialColors.getColor(
            ctx,
            com.google.android.material.R.attr.colorOutline,
            Color.GRAY,
        )
        val selectedBg = secondaryContainer
        val selectedInk = onSecondaryContainer
        val checked = intArrayOf(android.R.attr.state_checked)
        val empty = intArrayOf()
        chip.isEnabled = enabled
        chip.alpha = 1f
        chip.setTextColor(
            ColorStateList(arrayOf(checked, empty), intArrayOf(selectedInk, onSurfaceVariant)),
        )
        chip.chipBackgroundColor = ColorStateList(
            arrayOf(checked, empty),
            intArrayOf(selectedBg, Color.TRANSPARENT),
        )
        chip.chipStrokeColor = ColorStateList(
            arrayOf(checked, empty),
            intArrayOf(selectedInk, outline),
        )
        chip.chipIconTint = ColorStateList(arrayOf(checked, empty), intArrayOf(selectedInk, onSurfaceVariant))
    }

    override fun onResume() {
        super.onResume()
        fftEngineManager?.setPaused(false)
    }

    override fun onPause() {
        fftEngineManager?.setPaused(true)
        super.onPause()
    }

    override fun onDestroyView() {
        fftEngineManager?.release()
        fftEngineManager = null
        equalizerSpectrumView = null
        glPresetContainer = null
        llBandsContainer = null
        switchEqualizer = null
        spinnerDeviceProfile = null
        llCustomSlidersWrapper = null
        super.onDestroyView()
    }

    private companion object {
        /** Stable key used by EqualizerManager storage and preset matching. */
        const val CUSTOM_PRESET_KEY = "Custom"
    }
}
