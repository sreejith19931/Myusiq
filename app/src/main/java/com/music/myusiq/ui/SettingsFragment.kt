package com.music.myusiq.ui

import android.annotation.SuppressLint
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.google.android.material.transition.MaterialSharedAxis
import com.music.myusiq.R
import com.music.myusiq.utils.performHapticClick

class SettingsFragment : Fragment(R.layout.fragment_settings) {

    @SuppressLint("SetTextI18n")
    private fun setUpSettingsSearch(view: View) {
        val input = view.findViewById<com.google.android.material.textfield.TextInputEditText>(R.id.etSettingsSearch)
        // The landscape settings page has no search bar and fewer rows, so the
        // search setup must not run there. It used to crash on rotation.
        if (input == null) return
        val rows = listOfNotNull(
            view.findViewById<View>(R.id.hubAudio),
            view.findViewById<View>(R.id.hubAppearance),
            view.findViewById<View>(R.id.hubLyrics),
            view.findViewById<View>(R.id.hubLibrary),
            view.findViewById<View>(R.id.hubMaintenance),
            view.findViewById<View>(R.id.hubAbout),
            view.findViewById<View>(R.id.hubWhatsNew),
            view.findViewById<View>(R.id.hubReportBug),
        )
        if (rows.size < 8) return
        // Keywords make sub-setting concepts findable from the hub without
        // turning every subpage into a separate search index.
        val keywords = mapOf(
            R.id.hubAudio to "equalizer eq preset bass boost virtualizer reverb loudness crossfade gapless replaygain replay gain speed tempo pitch balance mono ducking volume sleep timer fade bluetooth audio",
            R.id.hubAppearance to "theme light dark system palette colors colour font typography blur adaptive album art visualizer fft mini player",
            R.id.hubLyrics to "lyrics lyric offset sync transliterate editor single line overlay focus blur tap seek",
            R.id.hubLibrary to "library folders scan storage short audio filter auto improve janitor duplicates",
            R.id.hubMaintenance to "backup restore export import recovery history maintenance",
            R.id.hubAbout to "about version update changelog privacy",
            R.id.hubWhatsNew to "whats new changelog release notes",
            R.id.hubReportBug to "report bug log crash feedback",
        )
        val section1 = view.findViewById<View>(R.id.sectionSound)
        val card1 = rows[0].parent?.parent as? android.view.ViewGroup ?: return // card holding rows 0..2
        val section2 = view.findViewById<View>(R.id.sectionLibrary)
        val card2 = rows[3].parent?.parent as? android.view.ViewGroup ?: return // card holding rows 3..4
        val section3 = view.findViewById<View>(R.id.sectionAbout)
        // The About card hosts its row directly (no inner LinearLayout like
        // the other two cards), so one parent step reaches the card itself
        val card3 = rows[5].parent as? android.view.ViewGroup ?: return
        val card4 = rows[6].parent as? android.view.ViewGroup ?: return
        val divAudioAppearance = view.findViewById<View>(R.id.divAudioAppearance)
        val divAppearanceLyrics = view.findViewById<View>(R.id.divAppearanceLyrics)
        val divLibraryMaintenance = view.findViewById<View>(R.id.divLibraryMaintenance)

        fun applyFilter(query: String) {
            val q = query.trim()
            fun matches(row: View): Boolean {
                if (q.isEmpty()) return true
                val title = row.findViewById<TextView>(R.id.tvHubTitle).text.toString()
                val subtitle = row.findViewById<TextView>(R.id.tvHubSubtitle).text.toString()
                val extra = keywords[row.id].orEmpty()
                return title.contains(q, ignoreCase = true) ||
                    subtitle.contains(q, ignoreCase = true) ||
                    extra.contains(q, ignoreCase = true)
            }
            val vis1 = rows.take(3).map { matches(it) }
            rows.take(3).forEachIndexed { i, row -> row.visibility = if (vis1[i]) View.VISIBLE else View.GONE }
            val vis2 = rows.drop(3).take(2).map { matches(it) }
            rows.drop(3).take(2).forEachIndexed { i, row -> row.visibility = if (vis2[i]) View.VISIBLE else View.GONE }
            val vis3 = matches(rows[5])
            rows[5].visibility = if (vis3) View.VISIBLE else View.GONE
            val vis4 = matches(rows[6])
            rows[6].visibility = if (vis4) View.VISIBLE else View.GONE
            val vis5 = matches(rows[7])
            rows[7].visibility = if (vis5) View.VISIBLE else View.GONE

            val showS1 = q.isEmpty() || vis1.any { it }
            section1.visibility = if (showS1) View.VISIBLE else View.GONE
            card1.visibility = if (showS1) View.VISIBLE else View.GONE
            divAudioAppearance.visibility = if (vis1[0] && vis1[1]) View.VISIBLE else View.GONE
            divAppearanceLyrics.visibility = if (vis1[1] && vis1[2]) View.VISIBLE else View.GONE
            val showS2 = q.isEmpty() || vis2.any { it }
            section2.visibility = if (showS2) View.VISIBLE else View.GONE
            card2.visibility = if (showS2) View.VISIBLE else View.GONE
            divLibraryMaintenance.visibility = if (vis2[0] && vis2[1]) View.VISIBLE else View.GONE
            val showS3 = q.isEmpty() || vis3 || vis4 || vis5
            section3.visibility = if (showS3) View.VISIBLE else View.GONE
            card3.visibility = if (q.isEmpty() || vis3) View.VISIBLE else View.GONE
            card4.visibility = if (q.isEmpty() || vis4) View.VISIBLE else View.GONE
            // An empty card under a badge looks like a bug; hide it too.
            view.findViewById<View>(R.id.cardReportBug).visibility =
                if (q.isEmpty() || vis5) View.VISIBLE else View.GONE
        }

        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                applyFilter(s?.toString() ?: "")
                // Filtered content is shorter; a stale scroll offset would
                // otherwise leave the viewport past the end (blank screen)
                val sv = view.findViewById<android.widget.ScrollView>(R.id.svSettings)
                sv.scrollTo(0, 0)
            }
        })
    }

    override fun onDestroyView() {
        com.music.myusiq.utils.AppLog.d("SettingsLifecycle", "onDestroyView ${hashCode()}")
        super.onDestroyView()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {

        super.onViewCreated(view, savedInstanceState)
        
        setUpSettingsSearch(view)
        val header = view.findViewById<View>(R.id.settingsHeader)
        header?.visibility = View.VISIBLE
        header?.findViewById<TextView>(R.id.tvHeaderTitle)?.text = getString(R.string.i18n_settings)
        header?.findViewById<TextView>(R.id.tvHeaderSubtitle)?.visibility = View.GONE
        header?.findViewById<View>(R.id.btnBack)?.visibility = View.GONE

        // The landscape page has fewer rows than the portrait one, so every row
        // is looked up as a possible null. A missing row used to crash the page
        // on rotation.
        fun bindRow(id: Int, action: () -> Unit) {
            view.findViewById<View>(id)?.performHapticClick { action() }
        }
        bindRow(R.id.hubAudio) { navigateTo(R.id.dest_settings_audio) }
        bindRow(R.id.hubAppearance) { navigateTo(R.id.dest_settings_appearance) }
        bindRow(R.id.hubLyrics) { navigateTo(R.id.dest_settings_lyrics) }
        bindRow(R.id.hubLibrary) { navigateTo(R.id.dest_settings_library) }
        bindRow(R.id.hubMaintenance) { navigateTo(R.id.dest_settings_maintenance) }
        bindRow(R.id.hubReportBug) { openFragment(BugReportFragment()) }
        bindRow(R.id.hubAbout) { navigateTo(R.id.dest_about) }
        bindRow(R.id.hubWhatsNew) {
            com.music.myusiq.utils.ChangelogManager.showChangelog(requireActivity())
        }
    }

    private fun navigateTo(destinationId: Int) {
        openFragment(createFragment(destinationId))
    }

    private fun openFragment(fragment: Fragment) {
        exitTransition = MaterialSharedAxis(MaterialSharedAxis.X, true)
        reenterTransition = MaterialSharedAxis(MaterialSharedAxis.X, false)
        fragment.enterTransition = MaterialSharedAxis(MaterialSharedAxis.X, true)
        fragment.returnTransition = MaterialSharedAxis(MaterialSharedAxis.X, false)

        requireActivity().supportFragmentManager.beginTransaction()
            .add(R.id.navHostFragment, fragment)
            .hide(this)
            .addToBackStack(null)
            .commit()
    }


    private fun createFragment(id: Int): Fragment {
        return when (id) {
            R.id.dest_settings_audio -> AudioSettingsFragment()
            R.id.dest_settings_appearance -> AppearanceSettingsFragment()
            R.id.dest_settings_lyrics -> LyricsSettingsFragment()
            R.id.dest_settings_library -> LibrarySettingsFragment()
            R.id.dest_settings_maintenance -> MaintenanceSettingsFragment()
            R.id.dest_about -> AboutFragment()
            else -> AudioSettingsFragment()
        }
    }
}
