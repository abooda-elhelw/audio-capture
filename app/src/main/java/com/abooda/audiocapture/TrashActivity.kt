package com.abooda.audiocapture

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.io.File

/** The 24 hour bin. */
class TrashActivity : BaseActivity() {

    private lateinit var adapter: Adapter
    private lateinit var list: ListView
    private lateinit var empty: TextView
    private lateinit var emptyAll: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_trash)
        list = findViewById(R.id.list)
        empty = findViewById(R.id.empty)
        emptyAll = findViewById(R.id.empty_all)
        findViewById<View>(R.id.back).setOnClickListener { finish() }
        adapter = Adapter()
        list.adapter = adapter
        emptyAll.setOnClickListener {
            Trash.empty(this)
            refresh()
        }
        refresh()
    }

    private fun refresh() {
        val items = Trash.list(this)
        adapter.submit(items)
        empty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        emptyAll.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
    }

    private inner class Adapter : BaseAdapter() {
        private val items = ArrayList<Pair<File, Long>>()

        fun submit(list: List<Pair<File, Long>>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = items[position].first.absolutePath.hashCode().toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val v = convertView ?: LayoutInflater.from(this@TrashActivity)
                .inflate(R.layout.item_trash, parent, false)
            val (file, leftMs) = items[position]
            v.findViewById<TextView>(R.id.name).text = Trash.originalName(file).removeSuffix(".mp3")
            val hours = (leftMs / 3_600_000L).toInt()
            v.findViewById<TextView>(R.id.left).text =
                if (hours <= 0) getString(R.string.trash_soon) else getString(R.string.trash_hours, hours)
            v.findViewById<LinearLayout>(R.id.delete).setOnClickListener {
                Trash.deleteForever(file)
                refresh()
            }
            return v
        }
    }
}
