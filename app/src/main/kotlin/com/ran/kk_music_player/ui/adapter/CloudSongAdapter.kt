package com.ran.kk_music_player.ui.adapter

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.ran.kk_music_player.R
import com.ran.kk_music_player.data.cover.CoverCache
import com.ran.kk_music_player.data.webdav.CloudFile
import com.ran.kk_music_player.databinding.ItemSongBinding

class CloudSongAdapter(
    private var files: List<CloudFile>,
    private val listener: OnItemClickListener
) : RecyclerView.Adapter<CloudSongAdapter.ViewHolder>() {

    private var nowPlayingMedia: String? = null

    interface OnItemClickListener {
        fun onFileClick(position: Int)
        fun onFolderClick(position: Int)
    }

    fun updateFiles(newFiles: List<CloudFile>) {
        files = newFiles
        notifyDataSetChanged()
    }

    fun setNowPlayingMedia(mediaUrl: String?) {
        if (nowPlayingMedia == mediaUrl) return
        nowPlayingMedia = mediaUrl
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemSongBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding).also { holder ->
            holder.itemView.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    if (files[pos].isDirectory) listener.onFolderClick(pos) else listener.onFileClick(pos)
                }
            }
        }
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val file = files[position]
        val context = holder.binding.root.context
        holder.binding.textTitle.text = if (file.isDirectory) file.name else file.displayTitle()
        bindNowPlayingIndicator(
            holder.binding.imageNowPlaying,
            !file.isDirectory && file.directUrl != null && file.directUrl == nowPlayingMedia
        )

        if (file.isDirectory) {
            if (file.name == "..") holder.binding.textArtist.setText(R.string.cloud_parent_directory)
            else holder.binding.textArtist.setText(R.string.cloud_directory)
            holder.binding.imageAlbumArt.setImageResource(R.drawable.ic_folder_24)
        } else {
            val artist = file.displayArtist()
            holder.binding.textArtist.text = if (artist.isNotEmpty()) {
                "$artist · ${file.getFormattedSize()}"
            } else {
                file.getFormattedSize()
            }
            val directUrl = file.directUrl
            val cacheFile = if (directUrl != null) CoverCache.coverFile(context, directUrl) else null
            if (cacheFile != null && cacheFile.exists()) {
                Glide.with(context)
                    .load(cacheFile)
                    .centerCrop()
                    .placeholder(R.drawable.ic_music_note_24)
                    .error(R.drawable.ic_music_note_24)
                    .into(holder.binding.imageAlbumArt)
            } else {
                holder.binding.imageAlbumArt.setImageResource(R.drawable.ic_music_note_24)
            }
        }
    }

    override fun getItemCount(): Int = files.size

    class ViewHolder(val binding: ItemSongBinding) : RecyclerView.ViewHolder(binding.root)
}
