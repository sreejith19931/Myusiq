package com.music.myusiq.ui

import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.edit
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.material.materialswitch.MaterialSwitch
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.R

class LibrarySettingsFragment : Fragment(R.layout.fragment_settings_library) {
    private val viewModel: PlaybackViewModel by activityViewModels()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        
        val header = view.findViewById<View>(R.id.libraryHeader)
        header.findViewById<TextView>(R.id.tvHeaderTitle).setText(R.string.library_and_storage)
        header.findViewById<TextView>(R.id.tvHeaderSubtitle).visibility = View.GONE
        header.findViewById<View>(R.id.btnBack).apply {
            visibility = View.VISIBLE
            setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        }

        val appContext = requireContext().applicationContext
        val sharedPreferences = com.music.myusiq.utils.MyusiqPrefs.get(requireContext())

        view.findViewById<View>(R.id.rowRescanLibrary).setOnClickListener {
            viewModel.forceScanMediaLibrary(requireContext())
            Toast.makeText(requireContext(), getString(R.string.i18n_rescan_started), Toast.LENGTH_SHORT).show()
        }

        view.findViewById<View>(R.id.rowResetFolderRestrictions)?.setOnClickListener {
            com.music.myusiq.utils.FolderPreferences(requireContext()).resetFolderRestrictions()
            viewModel.forceScanMediaLibrary(requireContext())
            Toast.makeText(requireContext(), getString(R.string.i18n_folder_restrictions_cleared), Toast.LENGTH_SHORT).show()
        }

        val switchFilter = view.findViewById<MaterialSwitch>(R.id.switchFilterShort)
        switchFilter.isChecked = com.music.myusiq.utils.MyusiqPrefs.isFilterShortAudioEnabled(requireContext())
        switchFilter.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferences.edit {
                putBoolean(com.music.myusiq.utils.MyusiqPrefs.KEY_FILTER_SHORT_AUDIO, isChecked)
            }
            Toast.makeText(requireContext(), R.string.library_rescan_to_apply, Toast.LENGTH_SHORT).show()
        }

        val switchAutoImprove = view.findViewById<MaterialSwitch>(R.id.switchAutoImprove)
        val isAutoImproveEnabled = com.music.myusiq.utils.MyusiqPrefs.isAutoImproveEnabled(requireContext())
        switchAutoImprove.isChecked = isAutoImproveEnabled
        // Restored settings can have the switch on while the periodic work is
        // missing (a restore does not copy WorkManager's database).
        com.music.myusiq.service.JanitorAutoImprove.ensureScheduled(appContext)

        fun launchJanitorAutoFixIfUnfixedExist() {
            val songs = viewModel.songsLibrary.value
            viewLifecycleOwner.lifecycleScope.launch {
                // Checking artwork reads files and may extract tags; keep the
                // whole-library check off the main thread.
                val unfixedExist = withContext(Dispatchers.IO) {
                    val fileExtRegex = Regex("(?i)\\.(mp3|m4a|flac|wav|aac|ogg|wma)$")
                    val genericTitleRegex = Regex("(?i)^(track|audio|sound|recording)[_\\s\\-]*\\d*$")
                    songs.any { song ->
                        val isUnknownArtist = com.music.myusiq.utils.CloudMetadataResolver.isGenericArtist(song.artist)
                        val hasFileExt = fileExtRegex.containsMatchIn(song.title)
                        val isGenericTitle = genericTitleRegex.matches(song.title) || song.title.isBlank()
                        val hasClutter = com.music.myusiq.utils.YouTubeTitleCleaner.cleanTitle(song.title) != song.title
                        val missingArt = com.music.myusiq.utils.ArtworkUtils.getArtworkFile(
                            appContext, song.id, song.path, song.album, song.albumArtist,
                        ) == null
                        isUnknownArtist || hasFileExt || isGenericTitle || hasClutter || missingArt
                    }
                }
                if (!isAdded || !unfixedExist) return@launch
                val fragment = LibraryJanitorFragment().apply {
                    arguments = Bundle().apply {
                        putBoolean("auto_start_scan", true)
                    }
                }
                parentFragmentManager.beginTransaction()
                    .setCustomAnimations(R.anim.slide_in_right, R.anim.slide_out_left, R.anim.slide_in_left, R.anim.slide_out_right)
                    .add(R.id.navHostFragment, fragment)
                    .hide(this@LibrarySettingsFragment)
                    .addToBackStack(null)
                    .commit()
            }
        }

        switchAutoImprove.setOnCheckedChangeListener { _, isChecked ->
            sharedPreferences.edit {
                putBoolean(com.music.myusiq.utils.MyusiqPrefs.KEY_AUTO_IMPROVE, isChecked)
                putBoolean(com.music.myusiq.utils.MyusiqPrefs.KEY_BACKGROUND_AUTO_SCAN, isChecked)
            }
            if (isChecked) {
                com.music.myusiq.service.JanitorAutoImprove.ensureScheduled(appContext)
                Toast.makeText(requireContext(), R.string.i18n_auto_improve_enabled, Toast.LENGTH_SHORT).show()
                launchJanitorAutoFixIfUnfixedExist()
            } else {
                com.music.myusiq.service.JanitorAutoImprove.cancel(appContext)
                Toast.makeText(requireContext(), R.string.i18n_auto_improve_disabled, Toast.LENGTH_SHORT).show()
            }
        }

        view.findViewById<View>(R.id.rowLibraryJanitor).setOnClickListener {
            parentFragmentManager.beginTransaction()
                .setCustomAnimations(R.anim.slide_in_right, R.anim.slide_out_left, R.anim.slide_in_left, R.anim.slide_out_right)
                .add(R.id.navHostFragment, LibraryJanitorFragment())
                .hide(this)
                .addToBackStack(null)
                .commit()
        }

        view.findViewById<View>(R.id.rowMetadataHistory).setOnClickListener {
            parentFragmentManager.beginTransaction()
                .setCustomAnimations(R.anim.slide_in_right, R.anim.slide_out_left, R.anim.slide_in_left, R.anim.slide_out_right)
                .add(R.id.navHostFragment, MetadataHistoryFragment())
                .hide(this)
                .addToBackStack(null)
                .commit()
        }

        view.bindSwitchRows()
    }
}
