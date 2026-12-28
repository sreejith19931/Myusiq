package com.music.myusiq.ui.components

import android.content.ContentUris
import android.content.Context
import android.os.Bundle
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.Size
import android.content.res.ColorStateList
import android.widget.ImageButton
import android.widget.ImageView
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.net.Uri
import android.text.InputType
import android.text.format.DateUtils
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.color.MaterialColors
import com.music.myusiq.R
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.domain.models.Song
import com.music.myusiq.domain.models.TrackBookmark
import com.music.myusiq.domain.usecase.MoodClassifier
import com.music.myusiq.utils.TagValues
import com.music.myusiq.utils.fetchTrackDetailedInfo
import com.music.myusiq.MainApplication
import com.music.myusiq.service.SeriesResumePlanner
import com.music.myusiq.utils.rating.RatingRules
import com.music.myusiq.utils.rating.TrackRatingStore
import kotlinx.coroutines.delay
import java.util.Locale

class TrackInfoBottomSheet : ThemedBottomSheetDialogFragment() {
    private val viewModel: PlaybackViewModel by activityViewModels()

    private var selectedArtworkUri: Uri? = null
    private var ivEditAlbumArtRef: ImageView? = null

    private val pickMedia = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            selectedArtworkUri = uri
            ivEditAlbumArtRef?.setImageURI(uri)
        }
    }

    private val pickGalleryImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedArtworkUri = uri
            ivEditAlbumArtRef?.setImageURI(uri)
        }
    }

    companion object {
        private const val ARG_SONG_ID = "arg_song_id"
        private const val ARG_START_EDIT = "arg_start_edit"

        fun newInstance(songId: Long, startEdit: Boolean = false): TrackInfoBottomSheet {
            return TrackInfoBottomSheet().apply {
                arguments = Bundle().apply {
                    putLong(ARG_SONG_ID, songId)
                    putBoolean(ARG_START_EDIT, startEdit)
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View? = inflater.inflate(R.layout.dialog_track_info, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val songId = arguments?.getLong(ARG_SONG_ID) ?: return
        val startEdit = arguments?.getBoolean(ARG_START_EDIT) ?: false
        val container = view.findViewById<LinearLayout>(R.id.infoPropertiesContainer)
        val progressBar = view.findViewById<ProgressBar>(R.id.infoProgressBar)
        val ivInfoAlbumArt = view.findViewById<ImageView>(R.id.ivInfoAlbumArt)
        val btnEdit = view.findViewById<MaterialButton>(R.id.btnEditFromInfo)
        val ratingSection = view.findViewById<View>(R.id.ratingSection)
        val tvRatingValue = view.findViewById<TextView>(R.id.tvRatingValue)
        val starButtons = listOf(
            R.id.btnRate1, R.id.btnRate2, R.id.btnRate3, R.id.btnRate4, R.id.btnRate5,
        ).map { view.findViewById<ImageButton>(it) }
        val bookmarksSection = view.findViewById<View>(R.id.bookmarksSection)
        val btnAddBookmark = view.findViewById<MaterialButton>(R.id.btnAddBookmark)
        val tvNoBookmarks = view.findViewById<TextView>(R.id.tvNoBookmarks)
        val bookmarksContainer = view.findViewById<LinearLayout>(R.id.bookmarksContainer)

        // The lookup runs in the view lifecycle, so closing the sheet cancels
        // it. It also holds the application context, so a slow answer cannot
        // touch a dead fragment.
        val appContext = requireContext().applicationContext

        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val library = viewModel.songsLibrary.value
            val song = library.find { it.id == songId } ?: return@launch

            val details = fetchTrackDetailedInfo(appContext, song)
            val bitmap = loadArtwork(appContext, song)
            val rating = viewModel.getTrackRating(song.path)
            val bookmarks = viewModel.getBookmarks(song.path)

            withContext(Dispatchers.Main) {
                if (!isAdded || view == null) return@withContext
                if (startEdit) {
                    displayEditTagsDialog(song)
                }
                progressBar.visibility = View.GONE
                container.visibility = View.VISIBLE

                ivInfoAlbumArt?.let { iv ->
                    iv.visibility = View.VISIBLE
                    if (bitmap != null) {
                        iv.setImageBitmap(bitmap)
                    } else {
                        iv.setImageResource(R.drawable.ic_music_note_2)
                    }
                }

                container.removeAllViews()
                addPropertyRow(container, getString(R.string.field_title), details.title)
                addPropertyRow(container, getString(R.string.field_artist), details.artist)
                addPropertyRow(container, getString(R.string.field_album), details.album)
                addPropertyRow(container, getString(R.string.field_year), details.year)
                addPropertyRow(container, getString(R.string.field_genre), details.genre)
                if (details.albumArtist.isNotBlank()) {
                    addPropertyRow(container, getString(R.string.field_album_artist), details.albumArtist)
                }
                if (details.composer.isNotBlank()) {
                    addPropertyRow(container, getString(R.string.field_composer), details.composer)
                }
                if (details.trackNumber > 0) {
                    addPropertyRow(container, getString(R.string.field_track_number), details.trackNumber.toString())
                }
                if (details.discNumber > 0) {
                    addPropertyRow(container, getString(R.string.field_disc_number), details.discNumber.toString())
                }
                if (details.extraArtists.isNotBlank()) {
                    addPropertyRow(container, getString(R.string.field_extra_artists), details.extraArtists)
                }
                if (details.extraGenres.isNotBlank()) {
                    addPropertyRow(container, getString(R.string.field_extra_genres), details.extraGenres)
                }
                addPropertyRow(container, getString(R.string.track_info_format), details.format)
                addPropertyRow(container, getString(R.string.track_info_bitrate), details.bitrate)
                addPropertyRow(container, getString(R.string.track_info_duration), details.duration)
                addPropertyRow(container, getString(R.string.track_info_size), details.size)
                addPropertyRow(container, getString(R.string.track_info_path), details.path)

                val filledColor = MaterialColors.getColor(
                    ratingSection,
                    androidx.appcompat.R.attr.colorPrimary,
                    0xFF6750A4.toInt(),
                )
                val emptyColor = MaterialColors.getColor(
                    ratingSection,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                    0xFF757575.toInt(),
                )
                var currentRating = rating
                // Tell TalkBack which star is the current rating, not just
                // "Rate N stars" for every button.
                starButtons.forEachIndexed { index, button ->
                    androidx.core.view.ViewCompat.setAccessibilityDelegate(
                        button,
                        object : androidx.core.view.AccessibilityDelegateCompat() {
                            override fun onInitializeAccessibilityNodeInfo(
                                host: View,
                                info: androidx.core.view.accessibility.AccessibilityNodeInfoCompat,
                            ) {
                                super.onInitializeAccessibilityNodeInfo(host, info)
                                info.isCheckable = true
                                info.isChecked = index < currentRating
                            }
                        },
                    )
                }
                fun renderRating(value: Int) {
                    currentRating = value
                    tvRatingValue.text = if (value <= 0) {
                        getString(R.string.rating_none)
                    } else {
                        getString(R.string.rating_value, value)
                    }
                    starButtons.forEachIndexed { index, button ->
                        val filled = index < value
                        button.setImageResource(if (filled) R.drawable.ic_star else R.drawable.ic_star_border)
                        button.imageTintList = ColorStateList.valueOf(if (filled) filledColor else emptyColor)
                        button.contentDescription = getString(R.string.rating_star_desc, index + 1)
                    }
                }
                ratingSection.visibility = View.VISIBLE
                renderRating(rating)
                starButtons.forEachIndexed { index, button ->
                    button.setOnClickListener {
                        val tapped = index + 1
                        val next = if (currentRating == tapped) 0 else tapped
                        renderRating(next)
                        viewModel.setTrackRating(song.path, next)
                    }
                }

                fun renderBookmarks(list: List<TrackBookmark>) {
                    val ctx = context ?: return
                    val density = resources.displayMetrics.density
                    val timeColor = MaterialColors.getColor(
                        bookmarksSection,
                        com.google.android.material.R.attr.colorOnSurface,
                        0xFF212121.toInt(),
                    )
                    val subColor = MaterialColors.getColor(
                        bookmarksSection,
                        com.google.android.material.R.attr.colorOnSurfaceVariant,
                        0xFF757575.toInt(),
                    )
                    bookmarksContainer.removeAllViews()
                    val sorted = list.sortedBy { it.positionMs }
                    tvNoBookmarks.visibility = if (sorted.isEmpty()) View.VISIBLE else View.GONE
                    sorted.forEach { bookmark ->
                        val row = LinearLayout(ctx).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            minimumHeight = (48 * density).toInt()
                            isClickable = true
                            setOnClickListener {
                                viewModel.jumpToBookmark(song, bookmark.positionMs)
                                dismiss()
                            }
                        }
                        val timeTv = TextView(ctx).apply {
                            text = DateUtils.formatElapsedTime(bookmark.positionMs / 1000)
                            textSize = 15f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(timeColor)
                            setPadding(0, 0, (12 * density).toInt(), 0)
                        }
                        val labelTv = TextView(ctx).apply {
                            text = bookmark.label
                            textSize = 14f
                            setTextColor(subColor)
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        }
                        val deleteBtn = ImageButton(ctx).apply {
                            setImageResource(R.drawable.ic_close)
                            imageTintList = ColorStateList.valueOf(subColor)
                            contentDescription = getString(R.string.bookmark_delete)
                            setPadding((12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt(), (12 * density).toInt())
                            layoutParams = LinearLayout.LayoutParams((48 * density).toInt(), (48 * density).toInt())
                            setOnClickListener {
                                viewLifecycleOwner.lifecycleScope.launch {
                                    viewModel.deleteBookmark(bookmark.id)
                                    val updated = viewModel.getBookmarks(song.path)
                                    if (isAdded) renderBookmarks(updated)
                                }
                            }
                        }
                        row.addView(timeTv)
                        row.addView(labelTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                        row.addView(deleteBtn)
                        bookmarksContainer.addView(row)
                    }
                }

                bookmarksSection.visibility = View.VISIBLE
                renderBookmarks(bookmarks)
                btnAddBookmark.setOnClickListener {
                    val current = viewModel.currentPlayingSong.value
                    if (current?.id != song.id) {
                        Toast.makeText(requireContext(), R.string.bookmark_not_playing, Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    val positionMs = viewModel.currentPosition.value.toLong()
                    showAddBookmarkDialog { label ->
                        viewLifecycleOwner.lifecycleScope.launch {
                            viewModel.addBookmark(song.path, positionMs, label)
                            val updated = viewModel.getBookmarks(song.path)
                            if (!isAdded) return@launch
                            renderBookmarks(updated)
                            Toast.makeText(requireContext(), R.string.bookmark_added, Toast.LENGTH_SHORT).show()
                        }
                    }
                }

                btnEdit.setOnClickListener {
                    displayEditTagsDialog(song)
                }
                view.findViewById<MaterialButton>(R.id.btnSetMood).setOnClickListener {
                    showMoodDialog(song)
                }
            }
        }
    }

    /** Album art for a track: the cached file first, then the audio tag. */
    private fun loadArtwork(context: Context, song: Song): Bitmap? {
        val artFile = com.music.myusiq.utils.ArtworkUtils.getArtworkFile(context, song.id, song.path, song.album, song.albumArtist)
        if (artFile != null && artFile.exists() && artFile.length() > 0) {
            return BitmapFactory.decodeFile(artFile.absolutePath)
        }
        return try {
            val trackUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.contentResolver.loadThumbnail(trackUri, Size(300, 300), null)
            } else {
                val retriever = MediaMetadataRetriever()
                retriever.setDataSource(context, trackUri)
                val artBytes = retriever.embeddedPicture
                retriever.release()
                artBytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun moodLabel(mood: String): String = when (mood) {
        MoodClassifier.MOOD_ENERGIZE -> getString(R.string.mood_energize)
        MoodClassifier.MOOD_RELAX -> getString(R.string.mood_relax)
        MoodClassifier.MOOD_PARTY -> getString(R.string.mood_party)
        MoodClassifier.MOOD_FOCUS -> getString(R.string.mood_focus)
        MoodClassifier.MOOD_ROMANCE -> getString(R.string.mood_romance)
        MoodClassifier.MOOD_DRIVE -> getString(R.string.mood_drive)
        else -> mood
    }

    /**
     * Manual mood override: writes a USER-sourced profile so the track lands
     * in the chosen mood mix, or clears it to restore engine classification.
     */
    private fun showMoodDialog(song: Song) {
        val context = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val profile = withContext(Dispatchers.IO) { viewModel.getTrackMood(song.id) }
            if (!isAdded) return@launch
            val hasOverride = profile?.sources
                ?.split(',')
                ?.any { it.trim() == "USER" } == true
            val moods = MoodClassifier.ALL_MOODS
            val labels = moods.map { moodLabel(it) }.toTypedArray()
            val checked = moods.indexOf(profile?.primaryMood).coerceAtLeast(0)

            val builder = MaterialAlertDialogBuilder(context)
                .setTitle(R.string.set_mood_title)
                .setSingleChoiceItems(labels, checked) { dialog, which ->
                    dialog.dismiss()
                    viewLifecycleOwner.lifecycleScope.launch {
                        viewModel.setTrackMood(song.id, moods[which])
                        if (!isAdded) return@launch
                        Toast.makeText(
                            context,
                            getString(R.string.mood_override_set, labels[which]),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
                .setNegativeButton(R.string.cancel, null)

            if (hasOverride) {
                builder.setNeutralButton(R.string.clear_mood_override) { dialog, _ ->
                    dialog.dismiss()
                    viewLifecycleOwner.lifecycleScope.launch {
                        viewModel.clearTrackMood(song.id)
                        if (!isAdded) return@launch
                        Toast.makeText(
                            context,
                            R.string.mood_override_cleared,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            builder.show()
        }
    }

    private fun displayEditTagsDialog(song: Song) {
        val context = context ?: return
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_edit_tags, null)
        val ivEditAlbumArt = dialogView.findViewById<ImageView>(R.id.ivEditAlbumArt)
        val btnChangeArt = dialogView.findViewById<View>(R.id.btnChangeArt)
        val etTitle = dialogView.findViewById<TextInputEditText>(R.id.etTitle)
        val etArtist = dialogView.findViewById<TextInputEditText>(R.id.etArtist)
        val etAlbum = dialogView.findViewById<TextInputEditText>(R.id.etAlbum)
        val etYear = dialogView.findViewById<TextInputEditText>(R.id.etYear)
        val etGenre = dialogView.findViewById<TextInputEditText>(R.id.etGenre)
        val etAlbumArtist = dialogView.findViewById<TextInputEditText>(R.id.etAlbumArtist)
        val etComposer = dialogView.findViewById<TextInputEditText>(R.id.etComposer)
        val etTrackNumber = dialogView.findViewById<TextInputEditText>(R.id.etTrackNumber)
        val etDiscNumber = dialogView.findViewById<TextInputEditText>(R.id.etDiscNumber)
        val etExtraArtists = dialogView.findViewById<TextInputEditText>(R.id.etExtraArtists)
        val etExtraGenres = dialogView.findViewById<TextInputEditText>(R.id.etExtraGenres)

        selectedArtworkUri = null
        ivEditAlbumArtRef = ivEditAlbumArt
        etTitle.setText(song.title)
        etArtist.setText(song.artist)
        etAlbum.setText(song.album)
        etAlbumArtist.setText(song.albumArtist)
        etComposer.setText(song.composer)
        if (song.trackNumber > 0) etTrackNumber.setText(song.trackNumber.toString())
        if (song.discNumber > 0) etDiscNumber.setText(song.discNumber.toString())
        etExtraArtists.setText(song.extraArtists)
        etExtraGenres.setText(song.extraGenres)

        // Year and genre used to be cleared when the field took focus, so
        // editing one field could wipe another. The value stays; a focus only
        // selects it, so typing replaces it in one move.
        etYear.setOnFocusChangeListener { field, hasFocus -> if (hasFocus) selectAll(field) }
        etGenre.setOnFocusChangeListener { field, hasFocus -> if (hasFocus) selectAll(field) }

        val appContext = context.applicationContext
        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            val details = fetchTrackDetailedInfo(appContext, song)
            val bitmap = loadArtwork(appContext, song)

            withContext(Dispatchers.Main) {
                if (!isAdded) return@withContext
                // A value the user typed while the lookup ran must win.
                if (etYear.text.isNullOrBlank()) etYear.setText(details.year)
                if (etGenre.text.isNullOrBlank()) etGenre.setText(details.genre)

                if (selectedArtworkUri == null) {
                    if (bitmap != null) {
                        ivEditAlbumArt.setImageBitmap(bitmap)
                    } else {
                        ivEditAlbumArt.setImageResource(R.drawable.ic_music_note_2)
                    }
                }
            }
        }

        btnChangeArt.setOnClickListener {
            try {
                pickMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (_: Exception) {
                pickGalleryImage.launch("image/*")
            }
        }

        val containerLayout = (dialogView as? android.widget.ScrollView)?.getChildAt(0) as? LinearLayout
        val btnSearchOnline = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.search_online_fix_metadata)
            setIconResource(R.drawable.ic_search)
            visibility = if (com.music.myusiq.utils.OfflineGate.networkAllowed()) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = 16
            }
            setOnClickListener {
                showManualSearchDialog(context, song) { candidate, artUri ->
                    etTitle.setText(candidate.foundTitle ?: song.title)
                    etArtist.setText(candidate.foundArtist ?: song.artist)
                    etAlbum.setText(candidate.album ?: song.album)
                    etYear.setText(candidate.year ?: "")
                    etGenre.setText(candidate.genre ?: "")
                    if (artUri != null) {
                        selectedArtworkUri = artUri
                        ivEditAlbumArt.setImageURI(artUri)
                    } else if (!candidate.artworkUrl.isNullOrBlank()) {
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                            val downloadedUri = viewModel.downloadImageToCache(appContext, candidate.artworkUrl)
                            withContext(Dispatchers.Main) {
                                if (!isAdded) return@withContext
                                if (downloadedUri != null) {
                                    selectedArtworkUri = downloadedUri
                                    ivEditAlbumArt.setImageURI(downloadedUri)
                                } else {
                                    com.bumptech.glide.Glide.with(appContext).load(candidate.artworkUrl).into(ivEditAlbumArt)
                                }
                            }
                        }
                    }
                }
            }
        }
        containerLayout?.addView(btnSearchOnline, 1)

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.edit_metadata_title)
            .setView(dialogView)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                val newTitle = etTitle.text?.toString()?.trim().orEmpty().ifBlank { song.title }
                val newArtist = etArtist.text?.toString()?.trim().orEmpty().ifBlank { song.artist }
                val newAlbum = etAlbum.text?.toString()?.trim().orEmpty().ifBlank { song.album }
                val newYear = etYear.text?.toString()?.trim().orEmpty()
                val newGenre = etGenre.text?.toString()?.trim().orEmpty()
                val newAlbumArtist = etAlbumArtist.text?.toString()?.trim().orEmpty()
                val newComposer = etComposer.text?.toString()?.trim().orEmpty()
                val newTrack = TagValues.parseNumber(etTrackNumber.text?.toString())
                val newDisc = TagValues.parseNumber(etDiscNumber.text?.toString())
                val newExtraArtists = TagValues.joinMulti(TagValues.splitMulti(etExtraArtists.text?.toString()))
                val newExtraGenres = TagValues.joinMulti(TagValues.splitMulti(etExtraGenres.text?.toString()))

                viewModel.permanentUpdateSongMetadata(
                    appContext, song.id, newTitle, newArtist, newAlbum,
                    newYear, newGenre, selectedArtworkUri, song.path,
                    albumArtist = newAlbumArtist,
                    extraArtists = newExtraArtists,
                    extraGenres = newExtraGenres,
                    trackNumber = newTrack,
                    discNumber = newDisc,
                    composer = newComposer,
                )
                if (isAdded) dismiss() // Close info sheet after saving
            }
            .show()
    }

    /** Asks for an optional label, then hands it to [onSave]. */
    private fun showAddBookmarkDialog(onSave: (String) -> Unit) {
        val ctx = context ?: return
        val pad = (24 * resources.displayMetrics.density).toInt()
        val input = TextInputEditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            maxLines = 1
        }
        val field = com.google.android.material.textfield.TextInputLayout(ctx).apply {
            hint = getString(R.string.bookmark_label_hint)
            addView(input)
        }
        val wrapper = FrameLayout(ctx).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(field)
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.bookmark_add)
            .setView(wrapper)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save) { _, _ ->
                onSave(input.text?.toString()?.trim().orEmpty())
            }
            .show()
    }

    /** Selects the whole value, so a tap in the field does not erase it. */
    private fun selectAll(field: View) {
        val editText = field as? android.widget.EditText ?: return
        editText.post { editText.setSelection(0, editText.text?.length ?: 0) }
    }

    /** Local 0..5 star rating, stored offline by track path. */
    private fun addRatingSection(parent: LinearLayout, song: Song) {
        val context = parent.context
        val section = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 8)
        }
        val label = TextView(context).apply {
            text = context.getString(R.string.rating_label)
            textSize = 12f
            setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF757575.toInt()))
        }
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val stars = ArrayList<TextView>()
        var current = TrackRatingStore.ratingFor(context, song.path)
        fun refreshStars() {
            stars.forEachIndexed { index, star ->
                star.text = if (index < current) "\u2605" else "\u2606"
                star.setTextColor(
                    MaterialColors.getColor(
                        context,
                        if (index < current) androidx.appcompat.R.attr.colorPrimary
                        else com.google.android.material.R.attr.colorOnSurfaceVariant,
                        0xFF757575.toInt(),
                    )
                )
            }
        }
        for (i in 1..RatingRules.MAX_STARS) {
            val star = TextView(context).apply {
                textSize = 26f
                setPadding(10, 0, 10, 0)
                contentDescription = context.getString(R.string.rating_star_cd, i)
                setOnClickListener {
                    current = TrackRatingStore.setRating(
                        context,
                        song.path,
                        if (current == i) 0 else i,
                    )
                    refreshStars()
                    Toast.makeText(context, context.getString(R.string.rating_set, current), Toast.LENGTH_SHORT).show()
                }
            }
            stars.add(star)
            row.addView(star)
        }
        refreshStars()
        section.addView(label)
        section.addView(row)
        parent.addView(section)
    }

    /** Per-track bookmarks and resume-series entry for audiobooks and podcasts. */
    private fun addBookmarksSection(parent: LinearLayout, song: Song) {
        val context = parent.context
        val appContext = context.applicationContext
        val persistence = (appContext as MainApplication).playbackPersistence
        val section = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 8)
        }
        val label = TextView(context).apply {
            text = context.getString(R.string.bookmark_section)
            textSize = 12f
            setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF757575.toInt()))
        }

        fun formatPosition(ms: Long): String {
            val totalSeconds = (ms / 1000L).toInt().coerceAtLeast(0)
            val h = totalSeconds / 3600
            val m = (totalSeconds % 3600) / 60
            val s = totalSeconds % 60
            return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            else String.format(Locale.US, "%d:%02d", m, s)
        }

        fun refresh() {
            viewLifecycleOwner.lifecycleScope.launch {
                val marks = withContext(Dispatchers.IO) { persistence.bookmarksFor(song.path) }
                val positions = withContext(Dispatchers.IO) { persistence.getResumePositions() }
                if (!isAdded) return@launch
                section.removeAllViews()
                section.addView(label)
                val isCurrent = viewModel.currentPlayingSong.value?.id == song.id

                if (isCurrent) {
                    val addButton = MaterialButton(
                        context,
                        null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle,
                    ).apply {
                        text = context.getString(R.string.bookmark_add)
                        setOnClickListener {
                            val pos = viewModel.currentPosition.value.toLong()
                            if (pos > 0L) {
                                viewLifecycleOwner.lifecycleScope.launch {
                                    withContext(Dispatchers.IO) { persistence.addBookmark(song.path, pos) }
                                    if (!isAdded) return@launch
                                    Toast.makeText(context, context.getString(R.string.bookmark_added), Toast.LENGTH_SHORT).show()
                                    refresh()
                                }
                            }
                        }
                    }
                    section.addView(addButton)
                }

                marks.forEach { mark ->
                    val row = TextView(context).apply {
                        textSize = 15f
                        setPadding(0, 14, 0, 14)
                        text = if (isCurrent) {
                            context.getString(R.string.bookmark_jump, formatPosition(mark.positionMs))
                        } else {
                            formatPosition(mark.positionMs)
                        }
                        if (isCurrent) {
                            setOnClickListener { viewModel.seekTo(mark.positionMs.toInt()) }
                        }
                        setOnLongClickListener {
                            viewLifecycleOwner.lifecycleScope.launch {
                                withContext(Dispatchers.IO) { persistence.removeBookmark(song.path, mark.positionMs) }
                                if (!isAdded) return@launch
                                Toast.makeText(context, context.getString(R.string.bookmark_remove), Toast.LENGTH_SHORT).show()
                                refresh()
                            }
                            true
                        }
                    }
                    section.addView(row)
                }

                // Resume series: the last chapter of a multi-file album with a
                // saved spot is where the listener stopped.
                val series = viewModel.songsLibrary.value
                    .filter { it.albumId != 0L && it.albumId == song.albumId }
                    .sortedBy { it.path }
                val resume = SeriesResumePlanner.next(
                    series,
                    positions,
                    normalize = { path ->
                        runCatching { com.music.myusiq.utils.PlatformUtils.normalizePath(path) }.getOrDefault(path)
                    },
                )
                if (resume != null) {
                    val resumeButton = MaterialButton(
                        context,
                        null,
                        com.google.android.material.R.attr.materialButtonOutlinedStyle,
                    ).apply {
                        text = context.getString(R.string.series_resume, formatPosition(resume.positionMs))
                        setOnClickListener {
                            viewModel.playSong(series, resume.songIndex)
                            viewLifecycleOwner.lifecycleScope.launch {
                                delay(800)
                                viewModel.seekTo(resume.positionMs.toInt())
                            }
                        }
                    }
                    section.addView(resumeButton)
                }
            }
        }
        parent.addView(section)
        refresh()
    }

    private fun addPropertyRow(parent: LinearLayout, label: String, value: String) {
        val context = parent.context
        val itemLayout = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 8)
        }
        val labelTv = TextView(context).apply {
            text = label
            textSize = 12f
            setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurfaceVariant, 0xFF757575.toInt()))
        }
        val valueTv = TextView(context).apply {
            text = value
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(MaterialColors.getColor(context, com.google.android.material.R.attr.colorOnSurface, 0xFF212121.toInt()))
        }
        itemLayout.addView(labelTv)
        itemLayout.addView(valueTv)
        parent.addView(itemLayout)
    }

    private fun showManualSearchDialog(
        context: android.content.Context,
        song: Song,
        onSelected: (com.music.myusiq.utils.CloudMetadata, Uri?) -> Unit
    ) {
        val dialogView = LayoutInflater.from(context).inflate(R.layout.dialog_manual_cloud_search, null)
        val etQuery = dialogView.findViewById<TextInputEditText>(R.id.etManualSearchQuery)
        val btnSearch = dialogView.findViewById<MaterialButton>(R.id.btnRunManualSearch)
        val progress = dialogView.findViewById<ProgressBar>(R.id.progressManualSearch)
        val rvResults = dialogView.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.rvManualSearchResults)

        val initialQuery = "${song.artist} ${song.title}".trim().ifBlank { File(song.path).nameWithoutExtension }
        etQuery.setText(initialQuery)

        rvResults.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(context)

        var dialog: androidx.appcompat.app.AlertDialog? = null

        fun doSearch() {
            val q = etQuery.text?.toString()?.trim().orEmpty()
            if (q.isBlank()) return
            if (!com.music.myusiq.utils.OfflineGate.networkAllowed()) {
                Toast.makeText(context, R.string.janitor_offline_badge, Toast.LENGTH_SHORT).show()
                return
            }
            progress.visibility = View.VISIBLE
            rvResults.visibility = View.GONE

            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                // Same audio-identity process as the scan: keyword hits are
                // checked against the local file's waveform/chroma and the
                // album/artist catalogs are searched for the real recording.
                val appCtx = context.applicationContext
                val waveform = com.music.myusiq.domain.usecase.AudioFingerprintingUseCase()
                    .resolveWaveform(song, appCtx)
                val results = com.music.myusiq.domain.usecase.MatchSearchUseCase()
                    .searchByIdentity(appCtx, song, q, waveform)
                withContext(Dispatchers.Main) {
                    if (!isAdded) return@withContext
                    progress.visibility = View.GONE
                    rvResults.visibility = View.VISIBLE
                    if (results.isNotEmpty()) {
                        rvResults.adapter = CandidateResultsAdapter(results) { selectedCandidate ->
                            viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
                                val uri = selectedCandidate.artworkUrl?.let { viewModel.downloadImageToCache(context, it) }
                                withContext(Dispatchers.Main) {
                                    if (!isAdded) return@withContext
                                    onSelected(selectedCandidate, uri)
                                    dialog?.dismiss()
                                }
                            }
                        }
                    } else {
                        Toast.makeText(context, R.string.no_online_matches, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        btnSearch.setOnClickListener { doSearch() }

        dialog = MaterialAlertDialogBuilder(context)
            .setView(dialogView)
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.show()
        doSearch()
    }
}
