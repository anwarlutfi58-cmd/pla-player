package com.pla.player

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

/** One row of the results list: either a channel header or a song. */
sealed class RowItem {
    data class ChannelRow(val channel: ChannelResult) : RowItem()
    data class SongRow(val song: Song) : RowItem()

    /** Baris ujung daftar saat hasil lanjutan sedang dimuat. */
    object LoadingRow : RowItem()
}

/**
 * Results list rows.
 *
 * A SONG row is ONE accessibility unit for playing (title + channel +
 * duration in a single announcement), with two SEPARATE focusable
 * buttons beside it that never trigger playback:
 *  - heart: favorite toggle, labelled "Favoritkan [judul]" /
 *    "Hapus favorit [judul]", selected state announced;
 *  - ⋮ "Pilihan lain untuk [judul]": opens the Bagikan / Unduh Audio /
 *    Favorit menu.
 *
 * A CHANNEL row announces "Channel, [nama]..." and opens the channel's
 * works instead of playing.
 */
class SongAdapter(
    private var items: List<RowItem>,
    private val onSongClick: (Song) -> Unit,
    private val onChannelClick: (ChannelResult) -> Unit,
    private val onMoreClick: (Song) -> Unit,
    private val onFavoriteClick: (Song) -> Unit,
    private val isFavorite: (Song) -> Boolean
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    class SongHolder(view: View) : RecyclerView.ViewHolder(view) {
        val thumb: ImageView = view.findViewById(R.id.thumb)
        val title: TextView = view.findViewById(R.id.songTitle)
        val meta: TextView = view.findViewById(R.id.songMeta)
        val favoriteBtn: ImageButton = view.findViewById(R.id.rowFavorite)
        val moreBtn: ImageButton = view.findViewById(R.id.rowMore)
    }

    class LoadingHolder(view: View) : RecyclerView.ViewHolder(view)

    class ChannelHolder(view: View) : RecyclerView.ViewHolder(view) {
        val thumb: ImageView = view.findViewById(R.id.channelThumb)
        val name: TextView = view.findViewById(R.id.channelName)
    }

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is RowItem.ChannelRow -> TYPE_CHANNEL
        is RowItem.SongRow -> TYPE_SONG
        is RowItem.LoadingRow -> TYPE_LOADING
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_CHANNEL -> ChannelHolder(inflater.inflate(R.layout.item_channel, parent, false))
            TYPE_LOADING -> LoadingHolder(inflater.inflate(R.layout.item_loading, parent, false))
            else -> SongHolder(inflater.inflate(R.layout.item_song, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is RowItem.ChannelRow -> bindChannel(holder as ChannelHolder, item.channel)
            is RowItem.SongRow -> bindSong(holder as SongHolder, item.song)
            is RowItem.LoadingRow -> {
                holder.itemView.contentDescription =
                    "Memuat lagi hasil pencarian. Tunggu sebentar."
            }
        }
    }

    private fun bindChannel(holder: ChannelHolder, channel: ChannelResult) {
        holder.name.text = channel.name
        if (channel.thumbnailUrl.isNotBlank()) {
            holder.thumb.load(channel.thumbnailUrl) { crossfade(false); size(192, 144) }
        } else {
            holder.thumb.setImageDrawable(null)
        }
        holder.itemView.contentDescription = channel.announcement()
        holder.itemView.setOnClickListener { onChannelClick(channel) }
    }

    private fun bindSong(holder: SongHolder, song: Song) {
        holder.title.text = song.title
        holder.meta.text = "${song.channel} • ${Song.formatDuration(song.durationSeconds)}"
        if (song.thumbnailUrl.isNotBlank()) {
            holder.thumb.load(song.thumbnailUrl) { crossfade(false); size(192, 144) }
        } else {
            holder.thumb.setImageDrawable(null)
        }
        // One row = one complete TalkBack announcement for playing.
        holder.itemView.contentDescription = song.announcement()
        holder.itemView.setOnClickListener { onSongClick(song) }

        val fav = isFavorite(song)
        holder.favoriteBtn.isSelected = fav
        holder.favoriteBtn.setColorFilter(
            if (fav) Store.accentColor(holder.itemView.context).colorInt else Color.parseColor("#AAAAAA")
        )
        holder.favoriteBtn.contentDescription =
            if (fav) "Hapus dari Playlist ${song.title}" else "Simpan ke Playlist ${song.title}"
        holder.favoriteBtn.setOnClickListener { onFavoriteClick(song) }

        holder.moreBtn.contentDescription = "Pilihan lain untuk ${song.title}"
        holder.moreBtn.setOnClickListener { onMoreClick(song) }
    }

    override fun getItemCount(): Int = items.size

    fun currentItems(): List<RowItem> = items

    /** Songs only, in display order (channel header excluded). */
    fun currentSongs(): List<Song> = items.filterIsInstance<RowItem.SongRow>().map { it.song }

    fun submit(newItems: List<RowItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    /** Rebind one song's row (e.g. after its favorite state changed). */
    fun refreshSong(song: Song) {
        val idx = items.indexOfFirst { it is RowItem.SongRow && it.song.id == song.id }
        if (idx >= 0) notifyItemChanged(idx)
    }

    companion object {
        private const val TYPE_SONG = 0
        private const val TYPE_CHANNEL = 1
        private const val TYPE_LOADING = 2
    }
}
