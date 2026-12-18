package com.music.myusiq.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.edit
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.google.android.material.textfield.TextInputEditText
import com.music.myusiq.R
import com.music.myusiq.audio.BalanceMonoMath
import com.music.myusiq.audio.BalanceMonoStore
import com.music.myusiq.audio.PlaybackTuning
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.MyusiqPrefs
import com.music.myusiq.utils.ReplayGainUtil
import com.music.myusiq.utils.ScrobbleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@SuppressLint("UnsafeImplicitIntentLaunch")
class AudioSettingsFragment : Fragment(R.layout.fragment_settings_audio) {
    private val viewModel: PlaybackViewModel by activityViewModels()

    private fun scrobblePrefs(): android.content.SharedPreferences =
        requireContext().getSharedPreferences("scrobble_prefs", Context.MODE_PRIVATE)

    override fun onResume() {
        super.onResume()
        // Returning from the Last.fm browser approval: exchange the pending
        // request token for a session key without blocking the UI thread.
        val root = view ?: return
        val prefs = scrobblePrefs()
        if (ScrobbleManager.pendingLastFmToken(requireContext()) != null) {
            val appContext = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                val connected = withContext(Dispatchers.IO) {
                    ScrobbleManager.completeLastFmAuth(appContext)
                }
                if (!isAdded) return@launch
                val currentRoot = view ?: return@launch
                if (connected) {
                    updateLastFmStatus(currentRoot)
                    currentRoot.findViewById<MaterialSwitch>(R.id.switchScrobbleLf).isChecked = true
                } else {
                    // A rejected or expired token must not retry on every resume.
                    ScrobbleManager.setPendingLastFmToken(appContext, null)
                    Toast.makeText(
                        requireContext(), R.string.scrobble_lf_login_fail, Toast.LENGTH_LONG
                    ).show()
                }
            }
        } else {
            updateLastFmStatus(root)
        }
    }

    private fun updateLastFmStatus(root: View) {
        val status = root.findViewById<TextView>(R.id.tvLfStatus)
        val session = ScrobbleManager.lastFmSessionKey(requireContext())
        status.text = if (session.isNotBlank()) {
            getString(R.string.scrobble_lf_logged, ScrobbleManager.lastFmUsername(requireContext()))
        } else {
            getString(R.string.scrobble_lf_not_connected)
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val header = view.findViewById<View>(R.id.audioHeader)
        header.findViewById<TextView>(R.id.tvHeaderTitle).text = getString(R.string.playback_audio_title)
        header.findViewById<TextView>(R.id.tvHeaderSubtitle).visibility = View.GONE
        header.findViewById<View>(R.id.btnBack).apply {
            visibility = View.VISIBLE
            setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        }

        // Audio and playback settings live in app_prefs, the same file the
        // player and service read. Scrobble credentials live in scrobble_prefs.
        val sharedPreferences = MyusiqPrefs.get(requireContext())
        val scrobblePreferences = requireContext().getSharedPreferences("scrobble_prefs", Context.MODE_PRIVATE)

        // Equalizer
        view.findViewById<View>(R.id.rowSettingsEqualizer).setOnClickListener {
            parentFragmentManager.beginTransaction()
                .setCustomAnimations(R.anim.slide_in_right, R.anim.slide_out_left, R.anim.slide_in_left, R.anim.slide_out_right)
                .add(R.id.navHostFragment, EqualizerFragment())
                .hide(this)
                .addToBackStack(null)
                .commit()
        }

        // Crossfade
        val switchCrossfade = view.findViewById<MaterialSwitch>(R.id.switchCrossfade)
        val sliderCrossfade = view.findViewById<Slider>(R.id.sliderCrossfade)
        val tvCrossfadeDesc = view.findViewById<TextView>(R.id.tvCrossfadeDesc)

        val isCfEnabled = MyusiqPrefs.isCrossfadeEnabled(requireContext())
        val cfDuration = MyusiqPrefs.crossfadeDurationSeconds(requireContext())

        switchCrossfade.isChecked = isCfEnabled
        sliderCrossfade.visibility = if (isCfEnabled) View.VISIBLE else View.GONE
        sliderCrossfade.value = cfDuration
        tvCrossfadeDesc.text = getString(R.string.crossfade_desc, cfDuration.toInt())

        switchCrossfade.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferences.edit { putBoolean(MyusiqPrefs.KEY_CROSSFADE_ENABLED, isChecked) }
            sliderCrossfade.visibility = if (isChecked) View.VISIBLE else View.GONE
            viewModel.refreshAudioSettings()
        }

        sliderCrossfade.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                val safe = MyusiqPrefs.sanitizeCrossfadeDuration(value)
                sharedPreferences.edit { putFloat(MyusiqPrefs.KEY_CROSSFADE_DURATION, safe) }
                tvCrossfadeDesc.text = getString(R.string.crossfade_desc, safe.toInt())
                viewModel.refreshAudioSettings()
            }
        }

        // Bluetooth Auto-Actions
        val switchBtResume = view.findViewById<MaterialSwitch>(R.id.switchBtResume)
        switchBtResume.isChecked = MyusiqPrefs.resumeOnBluetoothConnect(requireContext())
        switchBtResume.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferences.edit { putBoolean(MyusiqPrefs.KEY_BLUETOOTH_RESUME, isChecked) }
            viewModel.notifySettingsChanged()
        }

        val switchUnplugPause = view.findViewById<MaterialSwitch>(R.id.switchUnplugPause)
        switchUnplugPause.isChecked = MyusiqPrefs.stopOnBluetoothUnplug(requireContext())
        switchUnplugPause.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferences.edit { putBoolean(MyusiqPrefs.KEY_BLUETOOTH_STOP, isChecked) }
            viewModel.notifySettingsChanged()
        }

        // Fade In
        val switchFadeIn = view.findViewById<MaterialSwitch>(R.id.switchFadeIn)
        switchFadeIn.isChecked = MyusiqPrefs.isFadeInEnabled(requireContext())
        switchFadeIn.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferences.edit { putBoolean(MyusiqPrefs.KEY_FADE_IN, isChecked) }
            viewModel.notifySettingsChanged()
        }

        // Mood Auto-DJ (endless mood queue)
        val switchAutoDj = view.findViewById<MaterialSwitch>(R.id.switchAutoDj)
        switchAutoDj.isChecked = MyusiqPrefs.isAutoDjEnabled(requireContext())
        switchAutoDj.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferences.edit { putBoolean(MyusiqPrefs.KEY_AUTO_DJ, isChecked) }
            viewModel.notifySettingsChanged()
        }

        // Ducking
        val switchDucking = view.findViewById<MaterialSwitch>(R.id.switchDucking)
        switchDucking.isChecked = MyusiqPrefs.isDuckingEnabled(requireContext())
        switchDucking.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferences.edit { putBoolean(MyusiqPrefs.KEY_DUCKING, isChecked) }
            viewModel.notifySettingsChanged()
        }

        // Skip silence (default off)
        val audioPrefs = MyusiqPrefs.get(requireContext())
        val switchSkipSilence = view.findViewById<MaterialSwitch>(R.id.switchSkipSilence)
        switchSkipSilence.isChecked = MyusiqPrefs.skipSilenceEnabled(requireContext())
        switchSkipSilence.setOnCheckedChangeListener { _, isChecked ->
            audioPrefs.edit { putBoolean(MyusiqPrefs.KEY_SKIP_SILENCE, isChecked) }
            viewModel.refreshAudioSettings()
        }

        // Pitch (default 1.00x; speed has its own button on the player)
        val sliderPitch = view.findViewById<Slider>(R.id.sliderPitch)
        val tvPitchValue = view.findViewById<TextView>(R.id.tvPitchValue)
        val initialPitch = PlaybackTuning.snapPitch(MyusiqPrefs.playbackPitch(requireContext()))
        sliderPitch.value = initialPitch
        tvPitchValue.text = String.format(Locale.US, "%.2f×", initialPitch)
        sliderPitch.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val snapped = PlaybackTuning.snapPitch(value)
            tvPitchValue.text = String.format(Locale.US, "%.2f×", snapped)
            audioPrefs.edit { putFloat(MyusiqPrefs.KEY_PLAYBACK_PITCH, snapped) }
            viewModel.refreshAudioSettings()
        }

        // Balance (-1 left .. +1 right, default centre)
        val sliderBalance = view.findViewById<Slider>(R.id.sliderBalance)
        val tvBalanceValue = view.findViewById<TextView>(R.id.tvBalanceValue)
        fun balanceLabel(value: Float): String {
            val snapped = BalanceMonoMath.snapBalance(value)
            val percent = kotlin.math.round(kotlin.math.abs(snapped) * 100f).toInt()
            return when {
                percent == 0 -> getString(R.string.audio_balance_centre)
                snapped < 0f -> getString(R.string.audio_balance_left_value, percent)
                else -> getString(R.string.audio_balance_right_value, percent)
            }
        }
        val initialBalance = BalanceMonoMath.snapBalance(MyusiqPrefs.audioBalance(requireContext()))
        sliderBalance.value = initialBalance
        tvBalanceValue.text = balanceLabel(initialBalance)
        sliderBalance.addOnChangeListener { _, value, fromUser ->
            if (!fromUser) return@addOnChangeListener
            val snapped = BalanceMonoMath.snapBalance(value)
            tvBalanceValue.text = balanceLabel(snapped)
            BalanceMonoStore.setBalance(requireContext(), snapped)
            viewModel.refreshAudioSettings()
        }

        // Mono (default off)
        val switchMono = view.findViewById<MaterialSwitch>(R.id.switchMono)
        switchMono.isChecked = MyusiqPrefs.audioMonoEnabled(requireContext())
        switchMono.setOnCheckedChangeListener { _, isChecked ->
            BalanceMonoStore.setMono(requireContext(), isChecked)
            viewModel.refreshAudioSettings()
        }

        // Shake to Shuffle
        val switchShakeToShuffle = view.findViewById<MaterialSwitch>(R.id.switchShakeToShuffle)
        switchShakeToShuffle.isChecked = MyusiqPrefs.isShakeToShuffleEnabled(requireContext())
        switchShakeToShuffle.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferences.edit { putBoolean(MyusiqPrefs.KEY_SHAKE_TO_SHUFFLE, isChecked) }
            viewModel.notifySettingsChanged()
        }

        // Audio Quality Badge
        val switchQualityBadge = view.findViewById<MaterialSwitch>(R.id.switchAudioQualityBadge)
        switchQualityBadge.isChecked = MyusiqPrefs.showAudioQualityBadge(requireContext())
        switchQualityBadge.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferences.edit { putBoolean(MyusiqPrefs.KEY_AUDIO_QUALITY_BADGE, isChecked) }
            viewModel.notifySettingsChanged()
        }

        // ReplayGain
        val switchReplayGain = view.findViewById<MaterialSwitch>(R.id.switchReplayGain)
        switchReplayGain.isChecked = MyusiqPrefs.isReplayGainEnabled(requireContext())
        switchReplayGain.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferences.edit { putBoolean(MyusiqPrefs.KEY_REPLAY_GAIN, isChecked) }
            ReplayGainUtil.clearCache()
            viewModel.notifySettingsChanged()
        }

        // Player Guide
        view.findViewById<View>(R.id.rowPlayerGuide).setOnClickListener {
            val dialogView = LayoutInflater.from(requireContext()).inflate(R.layout.dialog_player_guide, null)
            com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setView(dialogView)
                .setPositiveButton(R.string.got_it) { dialog, _ -> dialog.dismiss() }
                .show()
        }

        // ---- Scrobbling ----
        val switchLb = view.findViewById<MaterialSwitch>(R.id.switchScrobbleLb)
        val panelLb = view.findViewById<View>(R.id.panelListenBrainz)
        val etLbToken = view.findViewById<TextInputEditText>(R.id.etListenBrainzToken)
        val tvLbStatus = view.findViewById<TextView>(R.id.tvLbStatus)

        switchLb.isChecked = ScrobbleManager.isListenBrainzEnabled(requireContext())
        etLbToken.setText(ScrobbleManager.listenBrainzToken(requireContext()))
        panelLb.visibility = if (switchLb.isChecked) View.VISIBLE else View.GONE

        switchLb.setOnCheckedChangeListener { _, isChecked ->
            scrobblePreferences.edit { putBoolean("scrobble_lb_enabled", isChecked) }
            panelLb.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        // Save as the user types: pressing Back while the field has focus used
        // to leave the token unsaved.
        etLbToken.doAfterTextChanged { editable ->
            val token = editable?.toString()?.trim().orEmpty()
            scrobblePreferences.edit { putString("scrobble_lb_token", token) }
            if (token.isBlank()) tvLbStatus.text = ""
        }
        etLbToken.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                val token = etLbToken.text?.toString()?.trim().orEmpty()
                if (token.isNotBlank()) validateListenBrainzToken(etLbToken, tvLbStatus)
            }
        }
        etLbToken.setOnEditorActionListener { _, _, _ ->
            val token = etLbToken.text?.toString()?.trim().orEmpty()
            scrobblePreferences.edit { putString("scrobble_lb_token", token) }
            if (token.isBlank()) {
                tvLbStatus.text = ""
            } else {
                validateListenBrainzToken(etLbToken, tvLbStatus)
            }
            false
        }

        val switchLf = view.findViewById<MaterialSwitch>(R.id.switchScrobbleLf)
        val panelLf = view.findViewById<View>(R.id.panelLastFm)
        val etLfKey = view.findViewById<TextInputEditText>(R.id.etLastFmApiKey)
        val etLfSecret = view.findViewById<TextInputEditText>(R.id.etLastFmSecret)

        // The saved enabled flag is shown as it is. A session key is still
        // required before a scrobble can be sent; the status line says whether
        // the account is connected.
        switchLf.isChecked = ScrobbleManager.isLastFmEnabled(requireContext())
        etLfKey.setText(ScrobbleManager.lastFmApiKey(requireContext()))
        etLfSecret.setText(ScrobbleManager.lastFmSecret(requireContext()))
        panelLf.visibility = if (switchLf.isChecked) View.VISIBLE else View.GONE

        switchLf.setOnCheckedChangeListener { _, isChecked ->
            scrobblePreferences.edit { putBoolean("scrobble_lf_enabled", isChecked) }
            panelLf.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        etLfKey.doAfterTextChanged { editable ->
            scrobblePreferences.edit {
                putString("scrobble_lf_api_key", editable?.toString()?.trim().orEmpty())
            }
        }
        etLfSecret.doAfterTextChanged { editable ->
            scrobblePreferences.edit {
                putString("scrobble_lf_secret", editable?.toString()?.trim().orEmpty())
            }
        }

        view.findViewById<View>(R.id.btnLastFmLogin).setOnClickListener {
            val apiKey = etLfKey.text?.toString()?.trim().orEmpty()
            val secret = etLfSecret.text?.toString()?.trim().orEmpty()
            if (apiKey.isBlank() || secret.isBlank()) {
                Toast.makeText(requireContext(), R.string.scrobble_lf_needs_keys, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            scrobblePreferences.edit {
                putString("scrobble_lf_api_key", apiKey)
                putString("scrobble_lf_secret", secret)
            }
            val appContext = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                val authUri = withContext(Dispatchers.IO) {
                    ScrobbleManager.beginLastFmAuth(appContext)
                }
                if (!isAdded) return@launch
                if (authUri != null) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, authUri))
                    } catch (_: Exception) {
                        Toast.makeText(
                            requireContext(), R.string.scrobble_lf_login_fail, Toast.LENGTH_LONG
                        ).show()
                    }
                } else {
                    Toast.makeText(
                        requireContext(), R.string.scrobble_lf_login_fail, Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        updateLastFmStatus(view)
        view.bindSwitchRows()
    }

    private fun validateListenBrainzToken(
        etToken: TextInputEditText,
        tvStatus: TextView,
    ) {
        val token = etToken.text?.toString()?.trim().orEmpty()
        if (token.isBlank()) return
        tvStatus.setText(R.string.scrobble_lb_fail)
        viewLifecycleOwner.lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                ScrobbleManager.validateListenBrainzToken(token)
            }
            if (!isAdded || view == null) return@launch
            // Ignore a late answer for a token the user has already replaced.
            if (etToken.text?.toString()?.trim().orEmpty() != token) return@launch
            tvStatus.setText(if (ok) R.string.scrobble_lb_ok else R.string.scrobble_lb_fail)
        }
    }
}
