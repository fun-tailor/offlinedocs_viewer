package com.swan.offlinedocs.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.swan.offlinedocs.R
import com.swan.offlinedocs.data.DocLibrary
import com.swan.offlinedocs.databinding.DialogRebuildIndexBinding
import com.swan.offlinedocs.databinding.ItemRebuildLibraryBinding
import kotlin.math.roundToInt

object RebuildDialog {

    fun show(
        context: Context,
        libraries: List<DocLibrary>,
        onIncremental: () -> Unit,
        onFull: () -> Unit,
        onLibrary: (DocLibrary) -> Unit
    ) {
        val binding = DialogRebuildIndexBinding.inflate(LayoutInflater.from(context))
        val rowHeight = dp(context, 52)
        val collapsedCount = minOf(3, libraries.size)
        val maxVisibleRows = 5

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.rebuild_index)
            .setView(binding.root)
            .create()

        lateinit var adapter: LibraryAdapter

        fun updateListHeight() {
            val rows = if (adapter.expanded) {
                minOf(libraries.size, maxVisibleRows)
            } else {
                collapsedCount
            }
            binding.libraryList.layoutParams = binding.libraryList.layoutParams.apply {
                height = rowHeight * rows
            }
        }

        adapter = LibraryAdapter(libraries) { library ->
            dialog.dismiss()
            onLibrary(library)
        }

        binding.libraryList.layoutManager = LinearLayoutManager(context)
        binding.libraryList.adapter = adapter
        updateListHeight()

        val hiddenCount = libraries.size - collapsedCount
        if (hiddenCount > 0) {
            binding.btnMore.isVisible = true
            binding.btnMore.text = context.getString(R.string.rebuild_more, hiddenCount)
            binding.btnMore.setOnClickListener {
                adapter.expand()
                binding.btnMore.isVisible = false
                updateListHeight()
            }
        } else {
            binding.btnMore.isVisible = false
        }

        binding.btnIncremental.setOnClickListener {
            dialog.dismiss()
            onIncremental()
        }
        binding.btnFull.setOnClickListener {
            dialog.dismiss()
            onFull()
        }
        binding.btnCancelRebuild.setOnClickListener { dialog.dismiss() }

        dialog.setCanceledOnTouchOutside(true)
        dialog.show()
    }

    private class LibraryAdapter(
        private val libraries: List<DocLibrary>,
        private val onRefresh: (DocLibrary) -> Unit
    ) : RecyclerView.Adapter<LibraryAdapter.Holder>() {

        var expanded = false
            private set

        class Holder(val binding: ItemRebuildLibraryBinding) :
            RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            return Holder(
                ItemRebuildLibraryBinding.inflate(
                    LayoutInflater.from(parent.context),
                    parent,
                    false
                )
            )
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val library = libraries[position]
            holder.binding.tvLibName.text = library.name
            holder.binding.root.contentDescription =
                holder.binding.root.context.getString(R.string.rebuild_library_action) +
                    ", " + library.name
            holder.binding.btnRefresh.setOnClickListener { onRefresh(library) }
            holder.binding.root.setOnClickListener { onRefresh(library) }
        }

        override fun getItemCount(): Int =
            if (expanded) libraries.size else minOf(3, libraries.size)

        fun expand() {
            if (!expanded) {
                expanded = true
                notifyDataSetChanged()
            }
        }
    }
}

private fun dp(context: Context, value: Int): Int =
    (value * context.resources.displayMetrics.density).roundToInt()
