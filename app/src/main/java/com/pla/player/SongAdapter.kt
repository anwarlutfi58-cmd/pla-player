package com.pla.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load

/**
 * Song list rows. Each row is ONE accessibility unit: TalkBack announces
 * title + channel + duration together via the row contentDescription,
 * and child views are marked not important for accessibility.
 */
class SongAdapter(
    private var songs: List<Song>,
    private val onClick: (Int) -> Unit
) : RecyclerView.Adapter<SongAdapter.Holder>() {

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val thumb: ImageView = view.findViewById(R.id.thumb)
        val title: TextView = view.findViewById(R.id.songTitle)
        val meta: TextView = view.findViewById(R.id.songMeta)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_song, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val song = songs[position]
        holder.title.text = song.title
        holder.meta.text = "${song.channel} • ${Song.formatDuration(song.durationSeconds)}"
        if (song.thumbnailUrl.isNotBlank()) {
            holder.thumb.load(song.thumbnailUrl) {
                crossfade(true)
            }
        } else {
            holder.thumb.setImageDrawable(null)
        }
        // One row = one complete TalkBack announcement.
        holder.itemView.contentDescription = song.announcement()
        holder.itemView.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            onClick(if (pos != RecyclerView.NO_POSITION) pos else position)
        }
    }

    override fun getItemCount(): Int = songs.size

    fun currentSongs(): List<Song> = songs

    fun submit(newSongs: List<Song>) {
        songs = newSongs
        notifyDataSetChanged()
    }
}
