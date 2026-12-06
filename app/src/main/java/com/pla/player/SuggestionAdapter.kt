package com.pla.player

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Search-history suggestion rows (seperti YouTube): one row announces
 * "Pencarian sebelumnya: [kata]. Ketuk dua kali untuk mencari lagi.",
 * with a separate delete button labelled
 * "Hapus pencarian sebelumnya: [kata]".
 */
class SuggestionAdapter(
    private var terms: List<String>,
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
        val term = terms[position]
        holder.text.text = term
        holder.itemView.contentDescription =
            "Pencarian sebelumnya: $term. Ketuk dua kali untuk mencari lagi."
        holder.itemView.setOnClickListener { onClick(term) }
        holder.deleteBtn.contentDescription = "Hapus pencarian sebelumnya: $term"
        holder.deleteBtn.setOnClickListener { onDelete(term) }
    }

    override fun getItemCount(): Int = terms.size

    fun submit(newTerms: List<String>) {
        terms = newTerms
        notifyDataSetChanged()
    }
}
