package com.pla.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Baris saran pencarian seperti YouTube: riwayat lokal ("Pencarian
 * sebelumnya: ...", ada tombol hapus sendiri) dan saran online
 * ("Saran pencarian: ...", tanpa tombol hapus). Satu baris = satu
 * pengumuman pembaca layar utuh; ketuk = langsung mencari.
 */
class SuggestionAdapter(
    private var items: List<SuggestionItem>,
    private val onClick: (String) -> Unit,
    private val onDelete: (String) -> Unit
) : RecyclerView.Adapter<SuggestionAdapter.Holder>() {

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val text: TextView = view.findViewById(R.id.suggestionText)
        val deleteBtn: ImageButton = view.findViewById(R.id.suggestionDelete)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_suggestion, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        holder.text.text = item.term
        holder.itemView.contentDescription = item.announcement()
        holder.itemView.setOnClickListener { onClick(item.term) }
        if (item.fromHistory) {
            holder.deleteBtn.visibility = View.VISIBLE
            holder.deleteBtn.contentDescription =
                "Hapus pencarian sebelumnya: ${item.term}"
            holder.deleteBtn.setOnClickListener { onDelete(item.term) }
        } else {
            holder.deleteBtn.visibility = View.GONE
            holder.deleteBtn.setOnClickListener(null)
        }
    }

    override fun getItemCount(): Int = items.size

    fun currentItems(): List<SuggestionItem> = items

    fun submit(newItems: List<SuggestionItem>) {
        items = newItems
        notifyDataSetChanged()
    }
}
