package com.music.myusiq.ui.adapters

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import android.content.ContentUris
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import com.music.myusiq.utils.AppLog as Log
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import com.music.myusiq.R
import com.music.myusiq.utils.ThemeUtils
import com.music.myusiq.utils.isActivityDestroyed
import com.music.myusiq.ui.AlbumUIModel
import com.music.myusiq.utils.AlbumUtils
import androidx.core.net.toUri

class AlbumsAdapter(
    albumNames: List<AlbumUIModel>,
    private val onAlbumClick: (String, String, View) -> Unit,
) : ListAdapter<AlbumUIModel, AlbumsAdapter.BaseAlbumViewHolder>(AlbumsDiffCallback()) {
    private val listArtTargets = HashMap<BaseAlbumViewHolder, CustomTarget<Bitmap>>()

    init {
        stateRestorationPolicy = StateRestorationPolicy.PREVENT_WHEN_EMPTY
        submitList(albumNames)
    }

    /** Diff-based updates: only changed albums rebind (no art flicker, scroll preserved). */
    class AlbumsDiffCallback : DiffUtil.ItemCallback<AlbumUIModel>() {
        override fun areItemsTheSame(oldItem: AlbumUIModel, newItem: AlbumUIModel): Boolean =
            oldItem.name == newItem.name && oldItem.artist == newItem.artist

        override fun areContentsTheSame(oldItem: AlbumUIModel, newItem: AlbumUIModel): Boolean =
            oldItem == newItem
    }

    companion object {
        private const val VIEW_TYPE_LIST = 0
        private const val VIEW_TYPE_GRID = 1
    }

    // Tracks if layout should render as grid or list
    var isGridView: Boolean = true
        @SuppressLint("NotifyDataSetChanged")
        set(value) {
            field = value
            notifyDataSetChanged()
        }

    override fun getItemViewType(position: Int): Int {
        return if (isGridView) VIEW_TYPE_GRID else VIEW_TYPE_LIST
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BaseAlbumViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_TYPE_GRID) {
            val view = inflater.inflate(R.layout.item_album_grid, parent, false)
            AlbumGridViewHolder(view)
        } else {
            val view = inflater.inflate(R.layout.item_album_list, parent, false)
            AlbumListViewHolder(view)
        }
    }

    @SuppressLint("SetTextI18n")
    override fun onBindViewHolder(holder: BaseAlbumViewHolder, position: Int) {
        val album = getItem(position)

        holder.tvAlbumName.text = album.name
        holder.ivAlbumArt.transitionName = "album_art_${album.name}"
        
        if (holder is AlbumListViewHolder) {
            holder.tvAlbumArtist.text = album.artist
            holder.tvBadgeCount?.text = album.tracksCount.toString()
        } else {
            holder.tvAlbumArtist.text =
                "${album.artist} • ${album.tracksCount} ${if (album.tracksCount == 1) "Track" else "Tracks"}"
        }

        val representativeSong = album.firstTrack
        val groupingKey = if (representativeSong != null) {
            AlbumUtils.getGroupingKey(representativeSong.album, representativeSong.albumArtist)
        } else {
            AlbumUtils.getGroupingKey(album.name)
        }
        holder.itemView.setOnClickListener {
            Log.d("AlbumClick", "Clicked album: ${album.name}")
            onAlbumClick(album.name, groupingKey, holder.ivAlbumArt)
        }

        if (representativeSong != null) {
            val context = holder.itemView.context
            if (!context.isActivityDestroyed()) {
                val cachedArtFile = com.music.myusiq.utils.ArtworkUtils.getQuickArtworkFile(context, representativeSong.id, representativeSong.path, representativeSong.album, representativeSong.albumArtist)
                val sArtworkUri = "content://media/external/audio/albumart".toUri()
                val albumArtUri = ContentUris.withAppendedId(sArtworkUri, representativeSong.albumId)
                val modelToLoad: Any = cachedArtFile ?: albumArtUri
                val refreshStamp = com.music.myusiq.utils.ArtworkUtils.refreshStampFor(
                    representativeSong.path, representativeSong.id
                )
                val artSignature = ObjectKey(
                    com.music.myusiq.utils.ArtworkUtils.artworkSignature(cachedArtFile, refreshStamp)
                )

                if (holder is AlbumListViewHolder) {
                    listArtTargets.remove(holder)?.let { old ->
                        runCatching { Glide.with(context).clear(old) }
                    }
                    val target = object : CustomTarget<Bitmap>() {
                        override fun onResourceReady(resource: Bitmap, transition: Transition<in Bitmap>?) {
                            if (holder.bindingAdapterPosition == RecyclerView.NO_POSITION) return
                            holder.ivAlbumArt.setImageBitmap(resource)
                            val key = "${album.name}|${album.artist}|${representativeSong.id}|${representativeSong.path}"
                            applyPaletteToBadge(holder, key, resource)
                        }

                        override fun onLoadCleared(placeholder: Drawable?) {
                            holder.ivAlbumArt.setImageDrawable(placeholder)
                            resetBadgeColors(holder)
                        }
                    }
                    listArtTargets[holder] = target
                    Glide.with(context)
                        .asBitmap()
                        .load(modelToLoad)
                        .signature(artSignature)
                        .override(120, 120)
                        .placeholder(R.drawable.ic_music_note_2)
                        .error(R.drawable.ic_music_note_2)
                        .into(target)
                } else {
                    Glide.with(context)
                        .load(modelToLoad)
                        .signature(artSignature)
                        .override(300, 300)
                        .placeholder(R.drawable.ic_music_note_2)
                        .error(R.drawable.ic_music_note_2)
                        .into(holder.ivAlbumArt)
                }
            }
        } else {
            clearHolderArt(holder)
        }
    }

    private data class PaletteColors(val bgColor: Int, val contentColor: Int)
    private val paletteColorCache = android.util.LruCache<String, PaletteColors>(200)

    private fun applyPaletteToBadge(holder: AlbumListViewHolder, cacheKey: String, bitmap: Bitmap) {
        val cached = paletteColorCache.get(cacheKey)
        if (cached != null) {
            holder.layoutBadge?.backgroundTintList = ColorStateList.valueOf(cached.bgColor)
            holder.ivBadgeIcon?.imageTintList = ColorStateList.valueOf(cached.contentColor)
            holder.tvBadgeCount?.setTextColor(cached.contentColor)
            return
        }

        Palette.from(bitmap).generate { palette ->
            // Use Muted color for the background to keep it subtle but visible
            val bgColor = palette?.getMutedColor(Color.LTGRAY) ?: Color.LTGRAY
            
            // Use Vibrant color for the text/icon to make it pop
            val contentColor = palette?.getVibrantColor(Color.BLACK) 
                ?: palette?.getDarkVibrantColor(Color.BLACK)
                ?: Color.BLACK

            // Ensure sufficient contrast between content and its background
            val finalContentColor = if (ColorUtils.calculateContrast(contentColor, bgColor) < 3.0) {
                if (ColorUtils.calculateLuminance(bgColor) > 0.5) Color.BLACK else Color.WHITE
            } else {
                contentColor
            }

            paletteColorCache.put(cacheKey, PaletteColors(bgColor, finalContentColor))
            holder.layoutBadge?.backgroundTintList = ColorStateList.valueOf(bgColor)
            holder.ivBadgeIcon?.imageTintList = ColorStateList.valueOf(finalContentColor)
            holder.tvBadgeCount?.setTextColor(finalContentColor)
        }
    }

    private fun resetBadgeColors(holder: AlbumListViewHolder) {
        val bgColor = ThemeUtils.getThemeColor(holder.itemView.context, android.R.attr.colorBackground)
        val contentColor = ThemeUtils.getThemeColor(holder.itemView.context, android.R.attr.colorPrimary)
        
        holder.layoutBadge?.backgroundTintList = ColorStateList.valueOf(bgColor)
        holder.ivBadgeIcon?.imageTintList = ColorStateList.valueOf(contentColor)
        holder.tvBadgeCount?.setTextColor(contentColor)
    }

    override fun onViewRecycled(holder: BaseAlbumViewHolder) {
        super.onViewRecycled(holder)
        val context = holder.itemView.context
        listArtTargets.remove(holder)?.let { target ->
            if (!context.isActivityDestroyed()) runCatching { Glide.with(context).clear(target) }
        }
        clearHolderArt(holder)
    }

    fun updateAlbums(newAlbums: List<AlbumUIModel>) {
        submitList(newAlbums)
    }

    private fun clearHolderArt(holder: BaseAlbumViewHolder) {
        val context = holder.itemView.context
        if (!context.isActivityDestroyed()) {
            Glide.with(context).clear(holder.ivAlbumArt)
        }
        holder.ivAlbumArt.setImageResource(R.drawable.ic_music_note_2)
        if (holder is AlbumListViewHolder) {
            resetBadgeColors(holder)
        }
    }

    // Unified base structural reference wrapper
    abstract class BaseAlbumViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        abstract val ivAlbumArt: ImageView
        abstract val tvAlbumName: TextView
        abstract val tvAlbumArtist: TextView
    }
    class AlbumGridViewHolder(view: View) : BaseAlbumViewHolder(view) {
        override val ivAlbumArt: ImageView = view.findViewById(R.id.ivGridAlbumArt)
        override val tvAlbumName: TextView = view.findViewById(R.id.tvGridAlbumName)
        override val tvAlbumArtist: TextView = view.findViewById(R.id.tvGridAlbumArtist)
    }
    class AlbumListViewHolder(view: View) : BaseAlbumViewHolder(view) {
        override val ivAlbumArt: ImageView = view.findViewById(R.id.ivListAlbumArt)
        override val tvAlbumName: TextView = view.findViewById(R.id.tvListAlbumName)
        override val tvAlbumArtist: TextView = view.findViewById(R.id.tvListAlbumArtist)
        val layoutBadge: View? = view.findViewById(R.id.layoutAlbumBadge)
        val ivBadgeIcon: ImageView? = view.findViewById(R.id.ivBadgeIcon)
        val tvBadgeCount: TextView? = view.findViewById(R.id.tvBadgeCount)
    }
}
