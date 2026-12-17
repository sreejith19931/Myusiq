package com.music.myusiq.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.R
import com.music.myusiq.utils.MyusiqPrefs
import com.music.myusiq.utils.ScrobbleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AudioSettingsFragment : Fragment(R.layout.fragment_settings_audio) {
    private val viewModel: PlaybackViewModel by activityViewModels()

    /**
     * Audio and playback switches live in app_prefs (see [MyusiqPrefs]), which
     * is the file the service reads. Scrobble keys live in scrobble_prefs,
     * which is left out of Android backups.
     */
    private fun audioPrefs() = MyusiqPrefs.get(requireContext())

    private fun scrobblePrefs() =
        requireContext().getSharedPreferences("scrobble_prefs", Context.MODE_PRIVATE)

    @SuppressLint("UnsafeImplicitIntentLaunch")
    override fun onResume() {
        super.onResume()
        val root = view ?: return
        // Returning from the Last.fm browser approval: exchange the pending
        // request token for a session key, off the main thread so a slow or
        // offline network cannot freeze the screen.
        if (ScrobbleManager.pendingLastFmToken(requireContext()) != null) {
            val appContext = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                val connected = withContext(Dispatchers.IO) {
                    ScrobbleManager.completeLastFmAuth(appContext)
                }
                val currentView = view ?: return@launch
                if (connected) {
                    updateLastFmStatus(currentView)
                    currentView.findViewById<MaterialSwitch>(R.id.switchScrobbleLf)?.isChecked = true
                } else {
                    android.widget.Toast.makeText(
                        requireContext(), R.string.scrobble_lf_login_fail, android.widget.Toast.LENGTH_LONG
                    ).show()
                }
            }
        } else {
            updateLastFmStatus(root)
        }
    }

    private fun updateLastFmStatus(root: View) {
        val status = root.findViewById<TextView>(R.id.tvLfStatus) ?: return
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
        header.findViewById<TextView>(R.id.tvHeaderTitle).setText(R.string.audio_page_title)
        header.findViewById<TextView>(R.id.tvHeaderSubtitle).visibility = View.GONE
        header.findViewById<View>(R.id.btnBack).apply {
            visibility = View.VISIBLE
            setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        }

        val audioPrefs = audioPrefs()
        val scrobblePrefs = scrobblePrefs()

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

        val isCfEnabled = audioPrefs.getBoolean(MyusiqPrefs.KEY_CROSSFADE_ENABLED, false)
        val cfDuration = MyusiqPrefs.crossfadeDurationSeconds(requireContext())

        switchCrossfade.isChecked = isCfEnabled
        sliderCrossfade.visibility = if (isCfEnabled) View.VISIBLE else View.GONE
        sliderCrossfade.value = cfDuration.coerceIn(1f, 10f)
        tvCrossfadeDesc.text = getString(R.string.crossfade_desc, cfDuration.toInt())

        switchCrossfade.setOnCheckedChangeListener { _, isChecked ->
            audioPrefs.edit { putBoolean(MyusiqPrefs.KEY_CROSSFADE_ENABLED, isChecked) }
            sliderCrossfade.visibility = if (isChecked) View.VISIBLE else View.GONE
            viewModel.refreshAudioSettings()
        }

        sliderCrossfade.addOnChangeListener { _, value, fromUser ->
            if (fromUser) {
                audioPrefs.edit { putFloat(MyusiqPrefs.KEY_CROSSFADE_DURATION, value) }
                tvCrossfadeDesc.text = getString(R.string.crossfade_desc, value.toInt())
                viewModel.refreshAudioSettings()
            }
        }

        // Bluetooth Auto-Actions
        val switchBtResume = view.findViewById<MaterialSwitch>(R.id.switchBtResume)
        switchBtResume.isChecked = MyusiqPrefs.resumeOnBluetoothConnect(requireContext())
        switchBtResume.setOnCheckedChangeListener { _, isChecked ->
            audioPrefs.edit { putBoolean(MyusiqPrefs.KEY_BLUETOOTH_RESUME, isChecked) }
            viewModel.notifySettingsChanged()
        }

        val switchUnplugPause = view.findViewById<MaterialSwitch>(R.id.switchUnplugPause)
        switchUnplugPause.isChecked = MyusiqPrefs.stopOnBluetoothUnplug(requireContext())
        switchUnplugPause.setOnCheckedChangeListener { _, isChecked ->
            audioPrefs.edit { putBoolean(MyusiqPrefs.KEY_BLUETOOTH_STOP, isChecked) }
            viewModel.notifySettingsChanged()
        }

        // Fade In
        val switchFadeIn = view.findViewById<MaterialSwitch>(R.id.switchFadeIn)
        switchFadeIn.isChecked = MyusiqPrefs.isFadeInEnabled(requireContext())
        switchFadeIn.setOnCheckedChangeListener { _, isChecked ->
            audioPrefs.edit { putBoolean(MyusiqPrefs.KEY_FADE_IN, isChecked) }
            viewModel.notifySettingsChanged()
        }

        // Mood Auto-DJ (endless mood queue)
        val switchAutoDj = view.findViewById<MaterialSwitch>(R.id.switchAutoDj)
        switchAutoDj.isChecked = MyusiqPrefs.isAutoDjEnabled(requireContext())
        switchAutoDj.setOnCheckedChangeListener { _, isChecked ->
            audioPrefs.edit { putBoolean(MyusiqPrefs.KEY_AUTO_DJ, isChecked) }
        }

        // Ducking
        val switchDucking = view.findViewById<MaterialSwitch>(R.id.switchDucking)
        switchDucking.isChecked = MyusiqPrefs.isDuckingEnabled(requireContext())
        switchDucking.setOnCheckedChangeListener { _, isChecked ->
            audioPrefs.edit { putBoolean(MyusiqPrefs.KEY_DUCKING, isChecked) }
            viewModel.notifySettingsChanged()
        }

        // Shake to Shuffle
        val switchShakeToShuffle = view.findViewById<MaterialSwitch>(R.id.switchShakeToShuffle)
        switchShakeToShuffle.isChecked = MyusiqPrefs.isShakeToShuffleEnabled(requireContext())
        switchShakeToShuffle.setOnCheckedChangeListener { _, isChecked ->
            audioPrefs.edit { putBoolean(MyusiqPrefs.KEY_SHAKE_TO_SHUFFLE, isChecked) }
        }

        // Audio Quality Badge
        val switchQualityBadge = view.findViewById<MaterialSwitch>(R.id.switchAudioQualityBadge)
        switchQualityBadge.isChecked = MyusiqPrefs.showAudioQualityBadge(requireContext())
        switchQualityBadge.setOnCheckedChangeListener { _, isChecked ->
            audioPrefs.edit { putBoolean(MyusiqPrefs.KEY_SHOW_QUALITY_BADGE, isChecked) }
        }

        // ReplayGain
        val switchReplayGain = view.findViewById<MaterialSwitch>(R.id.switchReplayGain)
        switchReplayGain.isChecked = MyusiqPrefs.isReplayGainEnabled(requireContext())
        switchReplayGain.setOnCheckedChangeListener { _, isChecked ->
            audioPrefs.edit { putBoolean(MyusiqPrefs.KEY_REPLAY_GAIN, isChecked) }
            com.music.myusiq.utils.ReplayGainUtil.clearCache()
            viewModel.notifySettingsChanged()
        }

        // Player Guide
        view.findViewById<View>(R.id.rowPlayerGuide).setOnClickListener {
            val dialogView = android.view.LayoutInflater.from(requireContext()).inflate(R.layout.dialog_player_guide, null)
            com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setView(dialogView)
                .setPositiveButton(R.string.got_it) { dialog, _ -> dialog.dismiss() }
                .show()
        }

        // ---- Scrobbling (stored in scrobble_prefs) ----
        val switchLb = view.findViewById<MaterialSwitch>(R.id.switchScrobbleLb)
        val panelLb = view.findViewById<View>(R.id.panelListenBrainz)
        val etLbToken = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etListenBrainzToken)
        val tvLbStatus = view.findViewById<TextView>(R.id.tvLbStatus)

        switchLb.isChecked = ScrobbleManager.isListenBrainzEnabled(requireContext())
        etLbToken.setText(ScrobbleManager.listenBrainzToken(requireContext()))
        panelLb.visibility = if (switchLb.isChecked) View.VISIBLE else View.GONE

        switchLb.setOnCheckedChangeListener { _, isChecked ->
            scrobblePrefs.edit { putBoolean("scrobble_lb_enabled", isChecked) }
            panelLb.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        etLbToken.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) {
                val token = etLbToken.text?.toString()?.trim().orEmpty()
                val changed = token != ScrobbleManager.listenBrainzToken(requireContext())
                scrobblePrefs.edit { putString("scrobble_lb_token", token) }
                if (changed && token.isNotBlank()) validateListenBrainzToken(etLbToken, tvLbStatus)
                if (!changed && token.isBlank()) tvLbStatus.text = ""
            }
        }

        etLbToken.setOnEditorActionListener { _, _, _ ->
            scrobblePrefs.edit { putString("scrobble_lb_token", etLbToken.text?.toString()?.trim().orEmpty()) }
            validateListenBrainzToken(etLbToken, tvLbStatus)
            false
        }

        val switchLf = view.findViewById<MaterialSwitch>(R.id.switchScrobbleLf)
        val panelLf = view.findViewById<View>(R.id.panelLastFm)
        val etLfKey = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etLastFmApiKey)
        val etLfSecret = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etLastFmSecret)
        val btnLastFmLogin = view.findViewById<View>(R.id.btnLastFmLogin)

        switchLf.isChecked = ScrobbleManager.isLastFmEnabled(requireContext()) &&
            ScrobbleManager.lastFmSessionKey(requireContext()).isNotBlank()
        etLfKey.setText(ScrobbleManager.lastFmApiKey(requireContext()))
        etLfSecret.setText(ScrobbleManager.lastFmSecret(requireContext()))
        panelLf.visibility = if (switchLf.isChecked) View.VISIBLE else View.GONE

        switchLf.setOnCheckedChangeListener { _, isChecked ->
            scrobblePrefs.edit { putBoolean("scrobble_lf_enabled", isChecked) }
            panelLf.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        etLfKey.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) scrobblePrefs.edit { putString("scrobble_lf_api_key", etLfKey.text?.toString()?.trim().orEmpty()) }
        }
        etLfSecret.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) scrobblePrefs.edit { putString("scrobble_lf_secret", etLfSecret.text?.toString()?.trim().orEmpty()) }
        }

        btnLastFmLogin.setOnClickListener {
            val apiKey = etLfKey.text?.toString()?.trim().orEmpty()
            val secret = etLfSecret.text?.toString()?.trim().orEmpty()
            if (apiKey.isBlank() || secret.isBlank()) {
                android.widget.Toast.makeText(requireContext(), R.string.scrobble_lf_needs_keys, android.widget.Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            scrobblePrefs.edit {
                putString("scrobble_lf_api_key", apiKey)
                putString("scrobble_lf_secret", secret)
            }
            // The token request is a network call: keep it off the UI thread
            // and disable the button until the result comes back.
            btnLastFmLogin.isEnabled = false
            val appContext = requireContext().applicationContext
            viewLifecycleOwner.lifecycleScope.launch {
                val authUri = withContext(Dispatchers.IO) {
                    ScrobbleManager.beginLastFmAuth(appContext)
                }
                if (!isAdded) return@launch
                btnLastFmLogin.isEnabled = true
                if (authUri != null) {
                    try {
                        startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, authUri))
                    } catch (_: Exception) {
                        android.widget.Toast.makeText(requireContext(), R.string.scrobble_lf_login_fail, android.widget.Toast.LENGTH_LONG).show()
                    }
                } else {
                    android.widget.Toast.makeText(requireContext(), R.string.scrobble_lf_login_fail, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        }

        updateLastFmStatus(view)
    }

    private fun validateListenBrainzToken(
        etToken: com.google.android.material.textfield.TextInputEditText,
        tvStatus: TextView,
    ) {
        val token = etToken.text?.toString()?.trim().orEmpty()
        if (token.isBlank()) return
        tvStatus.setText(R.string.scrobble_lb_fail)
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                ScrobbleManager.validateListenBrainzToken(token)
            }
            if (!isAdded) return@launch
            tvStatus.setText(if (ok) R.string.scrobble_lb_ok else R.string.scrobble_lb_fail)
        }
    }
}
