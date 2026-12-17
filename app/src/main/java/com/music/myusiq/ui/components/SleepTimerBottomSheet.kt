package com.music.myusiq.ui.components

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import com.music.myusiq.R
import com.music.myusiq.ui.ThemeApplier
import com.music.myusiq.ui.ThemeRefreshable
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.PlayerButtonColors
import com.music.myusiq.utils.SleepEndMode
import com.music.myusiq.utils.ThemeUtils
import com.music.myusiq.utils.applyAppTypography

class SleepTimerBottomSheet : ThemedBottomSheetDialogFragment(), ThemeRefreshable {
    private val viewModel: PlaybackViewModel by activityViewModels()
    private lateinit var btnStopAfterTrack: MaterialButton
    private lateinit var btnStopAfterQueue: MaterialButton
    private lateinit var btnTurnOffTimer: MaterialButton
    private lateinit var btnStopFocusSession: MaterialButton
    private lateinit var tvFocusSessionStatus: android.widget.TextView
    private lateinit var chips: List<Chip>

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.dialog_sleep_timer, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val chip15 = view.findViewById<Chip>(R.id.chip15)
        val chip30 = view.findViewById<Chip>(R.id.chip30)
        val chip45 = view.findViewById<Chip>(R.id.chip45)
        val chip60 = view.findViewById<Chip>(R.id.chip60)
        chips = listOf(chip15, chip30, chip45, chip60)
        chips.forEach { it.applyAppTypography() }
        btnTurnOffTimer = view.findViewById(R.id.btnTurnOffTimer)
        btnStopAfterTrack = view.findViewById(R.id.btnStopAfterTrack)
        btnStopAfterQueue = view.findViewById(R.id.btnStopAfterQueue)
        tvFocusSessionStatus = view.findViewById(R.id.tvFocusSessionStatus)
        btnStopFocusSession = view.findViewById(R.id.btnStopFocusSession)

        chip15.setOnClickListener { startTimerAndDismiss(15) }
        chip30.setOnClickListener { startTimerAndDismiss(30) }
        chip45.setOnClickListener { startTimerAndDismiss(45) }
        chip60.setOnClickListener { startTimerAndDismiss(60) }
        btnTurnOffTimer.setOnClickListener { viewModel.cancelSleepTimer(); dismiss() }

        // End of current track (already existed) and end of the whole queue/album.
        btnStopAfterTrack.setOnClickListener {
            viewModel.setSleepEndMode(
                if (viewModel.sleepEndMode.value == SleepEndMode.TRACK) SleepEndMode.OFF
                else SleepEndMode.TRACK
            )
        }
        btnStopAfterQueue.setOnClickListener {
            viewModel.setSleepEndMode(
                if (viewModel.sleepEndMode.value == SleepEndMode.QUEUE) SleepEndMode.OFF
                else SleepEndMode.QUEUE
            )
        }

        view.findViewById<View>(R.id.btnFocus25).setOnClickListener { chooseFocusPlaylist(25, 5, 4) }
        view.findViewById<View>(R.id.btnFocus45).setOnClickListener { chooseFocusPlaylist(45, 15, 4) }
        view.findViewById<View>(R.id.btnFocus50).setOnClickListener { chooseFocusPlaylist(50, 10, 4) }
        btnStopFocusSession.setOnClickListener { viewModel.stopFocusSession() }

        setupObservers()
    }

    private fun chooseFocusPlaylist(workMinutes: Int, breakMinutes: Int, rounds: Int) {
        viewLifecycleOwner.lifecycleScope.launch {
            val choices = viewModel.getFocusPlaylistChoices()
            if (!isAdded) return@launch
            if (choices.isEmpty()) {
                Toast.makeText(requireContext(), R.string.focus_session_no_playlists, Toast.LENGTH_SHORT).show()
                return@launch
            }
            val labels = choices.map { it.second }.toTypedArray()
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.focus_session_choose_playlist)
                .setItems(labels) { _, which ->
                    val (id, _) = choices[which]
                    viewLifecycleOwner.lifecycleScope.launch {
                        val songs = viewModel.getFocusPlaylistSongs(id)
                        if (songs.isEmpty()) {
                            Toast.makeText(
                                requireContext(),
                                R.string.focus_session_playlist_empty,
                                Toast.LENGTH_SHORT,
                            ).show()
                        } else {
                            viewModel.startFocusSession(id, workMinutes, breakMinutes, rounds)
                            dismiss()
                        }
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
        }
    }

    private fun setupObservers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.isSleepTimerActive.collectLatest {
                        btnTurnOffTimer.visibility =
                            if (it || viewModel.sleepEndMode.value != SleepEndMode.OFF) View.VISIBLE else View.GONE
                    }
                }
                launch {
                    viewModel.sleepEndMode.collectLatest {
                        btnTurnOffTimer.visibility =
                            if (it != SleepEndMode.OFF || viewModel.isSleepTimerActive.value) View.VISIBLE else View.GONE
                        updateStopAfterTrackUI(viewModel.stopAfterCurrentTrack.value)
                        updateStopAfterQueueUI(it == SleepEndMode.QUEUE)
                    }
                }
                launch { viewModel.stopAfterCurrentTrack.collectLatest { updateStopAfterTrackUI(it) } }
                launch {
                    // Only the chip of the running countdown looks selected;
                    // inactive chips stay neutral so the options never read
                    // as "all selected".
                    kotlinx.coroutines.flow.combine(
                        viewModel.sleepTimerMinutes,
                        viewModel.currentVibrantColor
                    ) { minutes, color -> minutes to color }.collectLatest { (minutes, color) ->
                        updateChipStates(minutes, color)
                    }
                }
                launch {
                    kotlinx.coroutines.flow.combine(
                        viewModel.focusSessionActive,
                        viewModel.focusSessionLabel,
                        viewModel.focusSessionTimeLeft,
                    ) { active, label, left -> Triple(active, label, left) }.collectLatest { (active, label, left) ->
                        btnStopFocusSession.visibility = if (active) View.VISIBLE else View.GONE
                        tvFocusSessionStatus.visibility = if (active) View.VISIBLE else View.GONE
                        if (active) {
                            tvFocusSessionStatus.text = if (left.isNotBlank()) {
                                getString(R.string.focus_session_time_left, "$label · $left")
                            } else label
                        }
                    }
                }
            }
        }
    }

    override fun refreshTheme() {
        if (!isAdded || view == null) return
        val host = activity ?: return
        ThemeApplier.applySheetWindowTheme(host, this)
        if (::chips.isInitialized) {
            updateChipStates(viewModel.sleepTimerMinutes.value, viewModel.currentVibrantColor.value)
        }
    }

    private fun themedContext() = activity ?: requireContext()

    private fun updateChipStates(activeMinutes: Int, vibrantColor: Int?) {
        val context = themedContext()
        val accent = (vibrantColor
            ?: ThemeUtils.getThemeColor(context, androidx.appcompat.R.attr.colorPrimary)) or OPAQUE
        val onAccent = PlayerButtonColors.contentOn(accent)
        val defaultStroke = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOutlineVariant, Color.GRAY)
        val defaultText = MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.GRAY)

        chips.forEachIndexed { index, chip ->
            val minutes = (index + 1) * 15
            val isActive = minutes == activeMinutes
            chip.isChecked = isActive
            if (isActive) {
                chip.chipBackgroundColor = ColorStateList.valueOf(accent)
                chip.chipStrokeColor = ColorStateList.valueOf(accent)
                chip.setTextColor(onAccent)
                chip.chipIconTint = ColorStateList.valueOf(onAccent)
            } else {
                chip.chipBackgroundColor = ColorStateList.valueOf(Color.TRANSPARENT)
                chip.chipStrokeColor = ColorStateList.valueOf(defaultStroke)
                chip.setTextColor(defaultText)
                chip.chipIconTint = ColorStateList.valueOf(defaultText)
            }
        }
        btnTurnOffTimer.setTextColor(accent)
        updateStopAfterTrackUI(viewModel.stopAfterCurrentTrack.value)
        updateStopAfterQueueUI(viewModel.sleepEndMode.value == SleepEndMode.QUEUE)
    }

    private fun updateStopAfterTrackUI(isActive: Boolean) {
        val context = themedContext()
        val accent = (viewModel.currentVibrantColor.value
            ?: ThemeUtils.getThemeColor(context, androidx.appcompat.R.attr.colorPrimary)) or OPAQUE
        val color = if (isActive) accent
                    else MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.GRAY)
        btnStopAfterTrack.setTextColor(color)
        btnStopAfterTrack.iconTint = ColorStateList.valueOf(color)
        btnStopAfterTrack.setIconResource(if (isActive) R.drawable.ic_check else R.drawable.ic_stop_after_track)
    }

    private fun updateStopAfterQueueUI(isActive: Boolean) {
        val context = themedContext()
        val accent = (viewModel.currentVibrantColor.value
            ?: ThemeUtils.getThemeColor(context, androidx.appcompat.R.attr.colorPrimary)) or OPAQUE
        val color = if (isActive) accent
                    else MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, Color.GRAY)
        btnStopAfterQueue.setTextColor(color)
        btnStopAfterQueue.iconTint = ColorStateList.valueOf(color)
        btnStopAfterQueue.setIconResource(if (isActive) R.drawable.ic_check else R.drawable.ic_stop_after_track)
    }

    private fun startTimerAndDismiss(minutes: Int) {
        viewModel.startSleepTimer(minutes)
        dismiss()
    }

    companion object {
        const val TAG = "SleepTimerBottomSheet"
        private const val OPAQUE = 0xFF000000.toInt()
        fun newInstance() = SleepTimerBottomSheet()
    }
}
