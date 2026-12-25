package com.ran.kk_music_player.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.ran.kk_music_player.R
import com.ran.kk_music_player.data.model.Song
import com.ran.kk_music_player.databinding.ItemSongBinding
import com.ran.kk_music_player.playback.MediaItemFactory

class SongAdapter(
    private var songs: List<Song> = emptyList(),
    private val listener: OnItemClickListener
) : RecyclerView.Adapter<SongAdapter.SongViewHolder>() {

    private var nowPlayingMedia: String? = null

    fun interface OnItemClickListener {
        fun onItemClick(position: Int)
    }

    fun updateSongs(newSongs: List<Song>) {
        songs = newSongs
        notifyDataSetChanged()
    }

    fun setNowPlayingMedia(mediaUrl: String?) {
        if (nowPlayingMedia == mediaUrl) return
        nowPlayingMedia = mediaUrl
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SongViewHolder {
        val binding = ItemSongBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return SongViewHolder(binding).also { holder ->
            holder.itemView.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) listener.onItemClick(pos)
            }
        }
    }

    override fun onBindViewHolder(holder: SongViewHolder, position: Int) {
        val song = songs[position]
        holder.binding.textTitle.text = song.title
        holder.binding.textArtist.text = song.artist
        bindNowPlayingIndicator(holder.binding.imageNowPlaying, song.data == nowPlayingMedia)

        Glide.with(holder.binding.root.context)
            .load(MediaItemFactory.albumArtUri(song.albumId))
            .centerCrop()
            .placeholder(R.drawable.ic_music_note_24)
            .error(R.drawable.ic_music_note_24)
            .into(holder.binding.imageAlbumArt)
    }

    override fun getItemCount(): Int = songs.size

    class SongViewHolder(val binding: ItemSongBinding) : RecyclerView.ViewHolder(binding.root)
}
