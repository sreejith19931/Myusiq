@file:Suppress("DEPRECATION")

package com.music.myusiq.ui.adapters

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.ContentUris
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.provider.MediaStore
import androidx.core.graphics.ColorUtils
import android.view.LayoutInflater
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.PopupMenu
import androidx.constraintlayout.widget.Guideline
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.engine.DiskCacheStrategy
import com.bumptech.glide.signature.ObjectKey
import androidx.core.net.toUri
import com.music.myusiq.R
import com.music.myusiq.utils.ThemeUtils
import com.music.myusiq.utils.isActivityDestroyed
import com.music.myusiq.domain.models.Song
import java.io.File

data class TrackUiModel(
    val song: Song,
    val isFavorite: Boolean = false,
    val isActive: Boolean = false,
    val isPast: Boolean = false,
    val isPlaying: Boolean = false,
    val isSelected: Boolean = false,
    val progress: Float = 0f,
    val artworkSignature: Long = 0L,
    /**
     * When this is set the row is a section header, not a track. The text is
     * already complete ("1999 · 42 tracks"), so the bind is a single setText.
     */
    val sectionHeader: String? = null,
)

class TrackAdapter(
    private val isQueueMode: Boolean = false,
    private val onTrackClicked: (Song, ImageView, Int) -> Unit,
    private val onTrackLongClicked: ((Song) -> Unit)? = null,
    private val onOptionSelected: ((Song, itemId: Int) -> Unit)? = null,
    private val menuCustomizer: ((Song, Menu) -> Unit)? = null,
    /** Queue mode only: removes the row through the normal queue path. */
    private val onQueueRemove: ((Song) -> Unit)? = null,
) : ListAdapter<TrackUiModel, RecyclerView.ViewHolder>(TrackDiffCallback()), android.widget.SectionIndexer {

    private companion object {
        const val VIEW_TYPE_TRACK = 0
        const val VIEW_TYPE_SECTION = 1

        /** A local menu id: the queue menu is built in code, not from XML. */
        const val QUEUE_REMOVE_ITEM_ID = 1
    }

    var onOrderChangedListener: ((List<Song>) -> Unit)? = null
    private var sectionPositions = ArrayList<Int>()
    private var sectionsArray = arrayOf<Any>()

    override fun submitList(list: List<TrackUiModel>?) {
        updateSections(list ?: emptyList())
        super.submitList(list)
    }

    override fun submitList(list: List<TrackUiModel>?, commitCallback: Runnable?) {
        updateSections(list ?: emptyList())
        super.submitList(list, commitCallback)
    }

    private fun updateSections(list: List<TrackUiModel>) {
        val sections = ArrayList<String>()
        val positions = ArrayList<Int>()
        for (i in list.indices) {
            // Section headers are not part of the A-Z index.
            if (list[i].sectionHeader != null) continue
            val title = list[i].song.title.trim()
            val section = if (title.isNotEmpty()) title.first().uppercaseChar().toString() else "#"
            if (!sections.contains(section)) {
                sections.add(section)
                positions.add(i)
            }
        }
        sectionsArray = sections.toArray()
        sectionPositions = positions
    }

    override fun getSections(): Array<Any> = sectionsArray

    override fun getPositionForSection(sectionIndex: Int): Int {
        if (sectionIndex < 0 || sectionIndex >= sectionPositions.size) return 0
        return sectionPositions[sectionIndex]
    }

    override fun getSectionForPosition(position: Int): Int {
        if (position <= 0 || sectionPositions.isEmpty()) return 0
        for (i in sectionPositions.indices.reversed()) {
            if (position >= sectionPositions[i]) {
                return i
            }
        }
        return 0
    }

    override fun getItemViewType(position: Int): Int =
        if (getItem(position).sectionHeader != null) VIEW_TYPE_SECTION else VIEW_TYPE_TRACK

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_SECTION) {
            SectionHeaderViewHolder(inflater.inflate(R.layout.item_track_section_header, parent, false))
        } else {
            TrackViewHolder(inflater.inflate(R.layout.item_track, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (holder is SectionHeaderViewHolder) {
            holder.bind(getItem(position))
            return
        }
        val trackHolder = holder as? TrackViewHolder ?: return
        if (payloads.isNotEmpty()) {
            val model = getItem(position)
            var handled = false
            for (payload in payloads) {
                if (payload is Float) {
                    trackHolder.updateProgress(payload)
                    handled = true
                } else if (payload is Set<*>) {
                    if (payload.contains("PAYLOAD_SELECTED")) trackHolder.updateSelectionState(model)
                    if (payload.contains("PAYLOAD_FAVORITE")) trackHolder.updateFavoriteState(model)
                    if (payload.contains("PAYLOAD_ACTIVE") || payload.contains("PAYLOAD_PLAYING") || payload.contains("PAYLOAD_PROGRESS")) trackHolder.updatePlaybackState(model, isQueueMode)
                    handled = true
                }
            }
            if (!handled) {
                onBindViewHolder(holder, position)
            }
        } else {
            onBindViewHolder(holder, position)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val model = getItem(position)
        when (holder) {
            is SectionHeaderViewHolder -> holder.bind(model)
            is TrackViewHolder -> holder.bind(model, isQueueMode, model.artworkSignature, onTrackClicked, onTrackLongClicked, onOptionSelected, menuCustomizer, onQueueRemove)
        }
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        super.onViewRecycled(holder)
        val trackHolder = holder as? TrackViewHolder ?: return
        val context = trackHolder.itemView.context
        if (!context.isActivityDestroyed()) {
            Glide.with(context).clear(trackHolder.ivTrackArt)
        }
        trackHolder.stopVisualizerAnimation()
    }

    /** One setText per header; the label and the count are already formatted. */
    class SectionHeaderViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val tvSectionHeader: TextView = view.findViewById(R.id.tvSectionHeader)

        fun bind(model: TrackUiModel) {
            tvSectionHeader.text = model.sectionHeader.orEmpty()
        }
    }

    class TrackViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        private val tvTitle: TextView = view.findViewById(R.id.tvTrackTitle)
        private val tvArtist: TextView = view.findViewById(R.id.tvTrackArtist)
        val ivTrackArt: ImageView = view.findViewById(R.id.ivTrackArt)
        private val btnTrackOptions: View = view.findViewById(R.id.btnTrackOptions)
        private val ivFavorite: ImageView = view.findViewById(R.id.ivFavoriteIndicator)
        private val ivSelectionIndicator: ImageView = view.findViewById(R.id.ivSelectionIndicator)
        private val viewSelectionOverlay: View = view.findViewById(R.id.viewSelectionOverlay)
        private val viewPlayingIndicator: View = view.findViewById(R.id.viewPlayingIndicator)
        private val viewProgressShade: View = view.findViewById(R.id.viewProgressShade)
        private val guidelineProgress: Guideline = view.findViewById(R.id.guidelineProgress)
        private val layoutVisualizer: LinearLayout = view.findViewById(R.id.layoutVisualizer)
        private val bar1: View = view.findViewById(R.id.bar1)
        private val bar2: View = view.findViewById(R.id.bar2)
        private val bar3: View = view.findViewById(R.id.bar3)
        
        // Read the live theme on every use: a row holder outlives a theme
        // change, so cached colours would keep the old light/dark palette.
        private val colorPrimary: Int
            get() = ThemeUtils.getThemeColor(itemView.context, android.R.attr.colorPrimary)
        private val colorOnSurface: Int
            get() = ThemeUtils.getThemeColor(itemView.context, android.R.attr.textColorPrimary)
        private val colorOnSurfaceVariant: Int
            get() = ThemeUtils.getThemeColor(itemView.context, android.R.attr.textColorSecondary)
        private val colorSecondaryContainer: Int
            get() = ThemeUtils.getThemeColor(itemView.context, com.google.android.material.R.attr.colorSecondaryContainer)
        private val colorOnSecondaryContainer: Int
            get() = ThemeUtils.getThemeColor(itemView.context, com.google.android.material.R.attr.colorOnSecondaryContainer)

        private val animators = mutableListOf<ObjectAnimator>()

        fun updateProgress(progress: Float) {
            viewProgressShade.isVisible = true
            guidelineProgress.setGuidelinePercent(progress.coerceIn(0f, 1f))
        }

        fun updateSelectionState(model: TrackUiModel) {
            updateSpokenLabel(model)
            if (model.isSelected) {
                itemView.setBackgroundColor(ColorUtils.setAlphaComponent(colorPrimary, 40))
                ivSelectionIndicator.visibility = View.VISIBLE
                viewSelectionOverlay.visibility = View.VISIBLE
            } else {
                itemView.setBackgroundColor(Color.TRANSPARENT)
                ivSelectionIndicator.visibility = View.GONE
                viewSelectionOverlay.visibility = View.GONE
            }
        }

        fun updateFavoriteState(model: TrackUiModel) {
            ivFavorite.visibility = if (model.isFavorite) View.VISIBLE else View.INVISIBLE
        }

        fun updatePlaybackState(model: TrackUiModel, isQueueMode: Boolean) {
            updateSpokenLabel(model)
            val isCurrentlyActive = model.isActive
            val isCurrentlyPlaying = model.isPlaying

            if (isQueueMode) {
                // 0.65 keeps played rows clearly "dimmed" while staying legible
                // in light theme (0.45 made whole screens of history unreadable)
                itemView.alpha = if (isCurrentlyActive) 1.0f else (if (model.isPast) 0.65f else 1.0f)
            } else {
                itemView.alpha = 1.0f
            }

            if (isCurrentlyActive) {
                tvTitle.setTextColor(if (isCurrentlyPlaying) colorPrimary else colorOnSurface)
                tvArtist.setTextColor(if (isCurrentlyPlaying) colorPrimary else colorOnSurfaceVariant)
                viewPlayingIndicator.isVisible = isCurrentlyPlaying
                
                // Update progress shade
                viewProgressShade.isVisible = true
                guidelineProgress.setGuidelinePercent(model.progress)
                
                if (isCurrentlyPlaying) {
                    layoutVisualizer.visibility = View.VISIBLE
                    startVisualizerAnimation()
                    if (isQueueMode) {
                        itemView.backgroundTintList = ColorStateList.valueOf(colorSecondaryContainer)
                        tvTitle.setTextColor(colorOnSecondaryContainer)
                        tvArtist.setTextColor(colorOnSecondaryContainer)
                        bar1.setBackgroundColor(colorOnSecondaryContainer)
                        bar2.setBackgroundColor(colorOnSecondaryContainer)
                        bar3.setBackgroundColor(colorOnSecondaryContainer)
                    }
                } else {
                    stopVisualizerAnimation()
                    layoutVisualizer.visibility = View.GONE
                    viewPlayingIndicator.isVisible = false
                    if (isQueueMode) itemView.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                }
            } else {
                stopVisualizerAnimation()
                layoutVisualizer.visibility = View.GONE
                viewPlayingIndicator.isVisible = false
                viewProgressShade.isVisible = false
                tvTitle.setTextColor(colorOnSurface)
                tvArtist.setTextColor(colorOnSurfaceVariant)
                if (isQueueMode) itemView.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            }
        }

        fun bind(
            model: TrackUiModel,
            isQueueMode: Boolean,
            artworkSignature: Long?,
            onTrackClicked: (Song, ImageView, Int) -> Unit,
            onTrackLongClicked: ((Song) -> Unit)?,
            onOptionSelected: ((Song, itemId: Int) -> Unit)?,
            menuCustomizer: ((Song, Menu) -> Unit)?,
            onQueueRemove: ((Song) -> Unit)?,
        ) {
            val song = model.song
            tvTitle.text = song.title
            // Artist, then the year and the genre where the file really has
            // them. They share the one secondary line that already ellipsises,
            // so no row grows and nothing new is added to the layout.
            val year = com.music.myusiq.utils.YearParser.parse(song.year)
            val genre = song.genre.trim().takeIf { it.isNotEmpty() }
            val details = listOfNotNull(year?.toString(), genre).joinToString(" • ")
            tvArtist.text = if (details.isEmpty()) song.artist else "${song.artist} • $details"
            // No marquee on list rows: every visible row scrolling at its own
            // phase is visually noisy, wastes GPU and produces broken
            // two-segment renders. Lists use END ellipsis; the marquee stays
            // only on the full player surface.
            tvTitle.isSelected = false
            
            ivFavorite.visibility = if (model.isFavorite) View.VISIBLE else View.INVISIBLE
            
            // Selection State Overlay
            if (model.isSelected) {
                itemView.setBackgroundColor(ColorUtils.setAlphaComponent(colorPrimary, 40))
                ivSelectionIndicator.visibility = View.VISIBLE
                viewSelectionOverlay.visibility = View.VISIBLE
            } else {
                itemView.setBackgroundColor(Color.TRANSPARENT)
                ivSelectionIndicator.visibility = View.GONE
                viewSelectionOverlay.visibility = View.GONE
            }
            
            if (isQueueMode) {
                // The queue row has a menu too: Remove, so a track can go
                // without a swipe. It uses the queue's own removal path.
                btnTrackOptions.visibility = View.VISIBLE
                btnTrackOptions.setOnClickListener { v ->
                    if (onQueueRemove == null && onOptionSelected == null) {
                        return@setOnClickListener
                    }
                    val popup = PopupMenu(v.context, v)
                    if (onOptionSelected != null) {
                        // Trim Audio is offered from the queue too (same menu id as the track list).
                        popup.menu.add(Menu.NONE, R.id.action_trim_audio, 0, v.context.getString(R.string.trim_audio))
                    }
                    if (onQueueRemove != null) {
                        popup.menu.add(Menu.NONE, QUEUE_REMOVE_ITEM_ID, 1, v.context.getString(R.string.queue_remove_track))
                    }
                    popup.setOnMenuItemClickListener { menuItem ->
                        when (menuItem.itemId) {
                            QUEUE_REMOVE_ITEM_ID -> {
                                onQueueRemove?.invoke(song)
                                true
                            }
                            R.id.action_trim_audio -> {
                                onOptionSelected?.invoke(song, menuItem.itemId)
                                true
                            }
                            else -> false
                        }
                    }
                    popup.show()
                }
            } else if (onOptionSelected == null) {
                btnTrackOptions.visibility = View.GONE
                btnTrackOptions.setOnClickListener(null)
            } else {
                btnTrackOptions.visibility = View.VISIBLE
                btnTrackOptions.setOnClickListener { v ->
                    val popup = PopupMenu(v.context, v)
                    popup.menuInflater.inflate(R.menu.menu_track_options, popup.menu)
                    menuCustomizer?.invoke(song, popup.menu)
                    popup.setOnMenuItemClickListener { menuItem ->
                        onOptionSelected(song, menuItem.itemId)
                        true
                    }
                    popup.show()
                }
            }

            val context = itemView.context
            if (!context.isActivityDestroyed()) {
                val currentSignature = artworkSignature?.takeIf { it != 0L }
                    ?: com.music.myusiq.utils.ArtworkUtils.refreshStampFor(song.path, song.id)
                val cachedArtFile = com.music.myusiq.utils.ArtworkUtils.getQuickArtworkFile(context, song.id, song.path, song.album, song.albumArtist)

                if (cachedArtFile != null) {
                    val fileSignature = com.music.myusiq.utils.ArtworkUtils.artworkSignature(cachedArtFile, currentSignature)
                    Glide.with(context)
                        .asBitmap()
                        .load(cachedArtFile)
                        .signature(ObjectKey(fileSignature))
                        .placeholder(R.drawable.ic_music_note_2)
                        .error(R.drawable.ic_music_note_2)
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
                        .override(120, 120)
                        .into(ivTrackArt)
                } else {
                    val trackUri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, song.id)
                    val albumArtUri = if (song.albumId > 0) {
                        ContentUris.withAppendedId("content://media/external/audio/albumart".toUri(), song.albumId)
                    } else null

                    val albumRequest = albumArtUri?.let {
                        Glide.with(context)
                            .asBitmap()
                            .load(it)
                            .signature(ObjectKey(com.music.myusiq.utils.ArtworkUtils.artworkSignature(null, currentSignature)))
                            .error(R.drawable.ic_music_note_2)
                    }

                    val fileRequest = Glide.with(context)
                        .asBitmap()
                        .load(File(song.path))
                        .signature(ObjectKey(com.music.myusiq.utils.ArtworkUtils.artworkSignature(File(song.path), currentSignature)))
                        .error(albumRequest ?: Glide.with(context).asBitmap().load(R.drawable.ic_music_note_2))

                    Glide.with(context)
                        .asBitmap()
                        .load(trackUri)
                        .signature(ObjectKey(com.music.myusiq.utils.ArtworkUtils.artworkSignature(null, currentSignature)))
                        .placeholder(R.drawable.ic_music_note_2)
                        .error(fileRequest)
                        .diskCacheStrategy(DiskCacheStrategy.ALL)
                        .override(120, 120)
                        .into(ivTrackArt)
                }
            }

            ivTrackArt.transitionName = "track_art_${song.id}"

            // Visual State
            when {
                model.isActive && isQueueMode -> {
                    itemView.alpha = 1.0f
                    tvTitle.setTextColor(if (model.isPlaying) colorPrimary else colorOnSurface)
                    tvTitle.setTypeface(tvTitle.typeface, Typeface.BOLD)
                    tvArtist.setTextColor(if (model.isPlaying) colorPrimary else colorOnSurfaceVariant)
                    viewPlayingIndicator.isVisible = model.isPlaying
                    viewProgressShade.isVisible = true
                    guidelineProgress.setGuidelinePercent(model.progress)
                    
                    if (model.isPlaying) {
                        layoutVisualizer.visibility = View.VISIBLE
                        startVisualizerAnimation()
                        itemView.backgroundTintList = ColorStateList.valueOf(colorSecondaryContainer)
                        tvTitle.setTextColor(colorOnSecondaryContainer)
                        tvArtist.setTextColor(colorOnSecondaryContainer)
                        bar1.setBackgroundColor(colorOnSecondaryContainer)
                        bar2.setBackgroundColor(colorOnSecondaryContainer)
                        bar3.setBackgroundColor(colorOnSecondaryContainer)
                    } else {
                        stopVisualizerAnimation()
                        layoutVisualizer.visibility = View.GONE
                        viewPlayingIndicator.isVisible = false
                        itemView.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                    }
                }
                model.isPast && isQueueMode -> {
                    stopVisualizerAnimation()
                    layoutVisualizer.visibility = View.GONE
                    viewPlayingIndicator.isVisible = false
                    viewProgressShade.isVisible = false
                    itemView.alpha = 0.65f
                    itemView.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                    tvTitle.setTextColor(colorOnSurfaceVariant)
                    tvTitle.setTypeface(tvTitle.typeface, Typeface.BOLD)
                    tvArtist.setTextColor(colorOnSurfaceVariant)
                }
                else -> {
                    stopVisualizerAnimation()
                    layoutVisualizer.visibility = View.GONE
                    viewPlayingIndicator.isVisible = model.isPlaying && model.isActive
                    viewProgressShade.isVisible = model.isActive
                    if (model.isActive) guidelineProgress.setGuidelinePercent(model.progress)
                    
                    itemView.alpha = 1.0f
                    itemView.backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
                    tvTitle.setTextColor(colorOnSurface)
                    tvTitle.setTypeface(tvTitle.typeface, Typeface.BOLD)
                    tvArtist.setTextColor(colorOnSurfaceVariant)
                }
            }

            updateSpokenLabel(model)

            itemView.setOnClickListener {
                val position = bindingAdapterPosition
                if (position != RecyclerView.NO_POSITION) {
                    itemView.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    itemView.animate()
                        .scaleX(0.97f)
                        .scaleY(0.97f)
                        .setDuration(70)
                        .withEndAction {
                            itemView.animate().scaleX(1f).scaleY(1f).setDuration(100).start()
                            onTrackClicked(song, ivTrackArt, position)
                        }
                        .start()
                }
            }

            itemView.setOnLongClickListener {
                onTrackLongClicked?.invoke(song)
                true
            }
        }

        /**
         * One label for the whole row, with its state appended, so a ticked row
         * and the playing row do not sound like every other row.
         */
        fun updateSpokenLabel(model: TrackUiModel) {
            itemView.contentDescription = com.music.myusiq.utils.RowSpokenLabel.of(
                title = model.song.title,
                artist = model.song.artist,
                playing = model.isActive && model.isPlaying,
                selected = model.isSelected,
                playingLabel = itemView.context.getString(R.string.a11y_state_playing),
                selectedLabel = itemView.context.getString(R.string.a11y_state_selected),
            )
        }

        private fun startVisualizerAnimation() {
            if (animators.isNotEmpty()) return
            bar1.post { bar1.pivotY = bar1.height.toFloat() }

            bar2.post { bar2.pivotY = bar2.height.toFloat() }
            bar3.post { bar3.pivotY = bar3.height.toFloat() }
            animators.add(createBarAnimator(bar1, 360L, 0.2f))
            animators.add(createBarAnimator(bar2, 440L, 0.5f))
            animators.add(createBarAnimator(bar3, 400L, 0.0f))
            animators.forEach { it.start() }
        }

        fun stopVisualizerAnimation() {
            animators.forEach { it.cancel() }
            animators.clear()
            bar1.scaleY = 0.2f
            bar2.scaleY = 0.2f
            bar3.scaleY = 0.2f
        }

        private fun createBarAnimator(targetView: View, durationMs: Long, delayScale: Float): ObjectAnimator {
            return ObjectAnimator.ofFloat(targetView, "scaleY", 0.2f, 1.0f).apply {
                duration = durationMs
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = LinearInterpolator()
                startDelay = (durationMs * delayScale).toLong()
            }
        }
    }

    class TrackDiffCallback : DiffUtil.ItemCallback<TrackUiModel>() {
        override fun areItemsTheSame(oldItem: TrackUiModel, newItem: TrackUiModel): Boolean {
            // A header shares its first song's id, so the header flag must match too.
            return oldItem.song.id == newItem.song.id &&
                (oldItem.sectionHeader == null) == (newItem.sectionHeader == null)
        }

        override fun areContentsTheSame(oldItem: TrackUiModel, newItem: TrackUiModel): Boolean {
            return oldItem == newItem
        }

        override fun getChangePayload(oldItem: TrackUiModel, newItem: TrackUiModel): Any? {
            val payloads = mutableSetOf<String>()
            if (oldItem.isActive != newItem.isActive) payloads.add("PAYLOAD_ACTIVE")
            if (oldItem.isPlaying != newItem.isPlaying) payloads.add("PAYLOAD_PLAYING")
            if (oldItem.isFavorite != newItem.isFavorite) payloads.add("PAYLOAD_FAVORITE")
            if (oldItem.isSelected != newItem.isSelected) payloads.add("PAYLOAD_SELECTED")
            if (oldItem.progress != newItem.progress) payloads.add("PAYLOAD_PROGRESS")
            
            return payloads.ifEmpty { super.getChangePayload(oldItem, newItem) }
        }
    }
}
