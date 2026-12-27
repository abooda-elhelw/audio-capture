package com.abooda.audiocapture

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import java.io.File

/** Recording list with inline playback. */
class RecordingsAdapter(private val ctx: Context) : BaseAdapter() {

    private val items = ArrayList<File>()
    private val durations = HashMap<String, Long>()
    private val handler = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var playingPath: String? = null
    private var playingRow: View? = null
    private var playingProgress: ProgressBar? = null
    private var playingIcon: ImageView? = null

    var onEdit: ((File) -> Unit)? = null
    var onDelete: ((File) -> Unit)? = null

    fun submit(files: List<File>) {
        items.clear()
        items.addAll(files)
        durations.keys.retainAll(files.map { it.absolutePath }.toSet())
        notifyDataSetChanged()
    }

    fun stopPlayback() {
        handler.removeCallbacksAndMessages(null)
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        playingPath = null
        resetPlayingRow()
    }

    private fun resetPlayingRow() {
        playingProgress?.visibility = View.GONE
        playingProgress?.progress = 0
        playingIcon?.setImageResource(R.drawable.ic_play)
        (playingRow?.findViewById<View>(R.id.play))?.setBackgroundResource(R.drawable.bg_play)
        (playingRow?.findViewById<View>(R.id.card))?.setBackgroundResource(R.drawable.bg_row)
        playingRow = null
        playingProgress = null
        playingIcon = null
    }

    override fun getCount(): Int = items.size
    override fun getItem(position: Int): File = items[position]
    override fun getItemId(position: Int): Long = items[position].absolutePath.hashCode().toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val v = convertView ?: LayoutInflater.from(ctx).inflate(R.layout.item_recording, parent, false)
        val file = items[position]
        val name = v.findViewById<TextView>(R.id.name)
        val meta = v.findViewById<TextView>(R.id.meta)
        val dur = v.findViewById<TextView>(R.id.dur)
        val progress = v.findViewById<ProgressBar>(R.id.progress)
        val play = v.findViewById<LinearLayout>(R.id.play)
        val playIcon = v.findViewById<ImageView>(R.id.play_icon)
        val card = v.findViewById<LinearLayout>(R.id.card)
        val edit = v.findViewById<LinearLayout>(R.id.edit)

        val ms = durations.getOrPut(file.absolutePath) { Recordings.durationMs(file) }
        name.text = Recordings.displayName(file)
        meta.text = Fmt.date(file.lastModified())
        dur.text = Fmt.ms(ms)

        val isPlaying = file.absolutePath == playingPath
        playIcon.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        play.setBackgroundResource(if (isPlaying) R.drawable.bg_play_active else R.drawable.bg_play)
        card.setBackgroundResource(if (isPlaying) R.drawable.bg_row_playing else R.drawable.bg_row)
        progress.visibility = if (isPlaying) View.VISIBLE else View.GONE
        if (isPlaying) {
            playingRow = v
            playingProgress = progress
            playingIcon = playIcon
        }

        play.setOnClickListener { toggle(file, v, progress, playIcon, play, card, ms) }
        edit.setOnClickListener { onEdit?.invoke(file) }
        v.findViewById<LinearLayout>(R.id.delete).setOnClickListener { onDelete?.invoke(file) }
        return v
    }

    private fun toggle(
        file: File, row: View, progress: ProgressBar,
        playIcon: ImageView, play: LinearLayout, card: LinearLayout, durationMs: Long
    ) {
        if (playingPath == file.absolutePath) {
            stopPlayback()
            notifyDataSetChanged()
            return
        }
        stopPlayback()
        notifyDataSetChanged()
        val mp = MediaPlayer()
        player = mp
        playingPath = file.absolutePath
        playingRow = row
        playingProgress = progress
        playingIcon = playIcon
        progress.visibility = View.VISIBLE
        playIcon.setImageResource(R.drawable.ic_pause)
        play.setBackgroundResource(R.drawable.bg_play_active)
        card.setBackgroundResource(R.drawable.bg_row_playing)
        runCatching {
            mp.setDataSource(file.absolutePath)
            mp.prepare()
            mp.setOnCompletionListener {
                stopPlayback()
                notifyDataSetChanged()
            }
            mp.start()
        }.onFailure {
            stopPlayback()
            notifyDataSetChanged()
            return
        }
        val total = if (durationMs > 0) durationMs else mp.duration.toLong().coerceAtLeast(1L)
        val ticker = object : Runnable {
            override fun run() {
                val p = player ?: return
                runCatching {
                    val pos = p.currentPosition
                    progress.progress = ((pos.toFloat() / total) * 1000).toInt().coerceIn(0, 1000)
                    handler.postDelayed(this, 250)
                }
            }
        }
        handler.post(ticker)
    }
}
