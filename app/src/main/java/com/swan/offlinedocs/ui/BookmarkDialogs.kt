package com.swan.offlinedocs.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.WindowManager
import android.widget.GridLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.swan.offlinedocs.R
import com.swan.offlinedocs.databinding.DialogAddBookmarkBinding
import com.swan.offlinedocs.databinding.DialogBookmarksBinding
import com.swan.offlinedocs.databinding.ItemBookmarkBinding
import kotlin.math.roundToInt

object BookmarkDialogs {

    fun showAdd(
        context: Context,
        libraryName: String,
        path: String,
        defaultName: String,
        onSave: (name: String, colorIndex: Int) -> Unit
    ) {
        val binding = DialogAddBookmarkBinding.inflate(LayoutInflater.from(context))
        val originalName = defaultName.ifBlank { path }
        binding.etName.setText(originalName)
        binding.tvUrl.text = "$libraryName / $path"

        var selectedColor = IconPalette.defaultIndex(originalName)
        val swatches = ArrayList<TextView>(IconPalette.colors.size)
        val ringColor = if (isNight(context)) Color.WHITE else Color.BLACK

        fun currentName(): String =
            binding.etName.text?.toString()?.trim().orEmpty().ifBlank { originalName }

        fun updatePreview() {
            val color = IconPalette.colorAt(selectedColor)
            binding.tvPreview.text = IconPalette.initialOf(currentName())
            binding.tvPreview.setTextColor(contentColor(color))
            binding.tvPreview.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 16).toFloat()
                setColor(color)
            }
        }

        fun updateSwatches() {
            swatches.forEachIndexed { index, swatch ->
                val color = IconPalette.colorAt(index)
                swatch.text = if (index == selectedColor) "✓" else ""
                swatch.setTextColor(contentColor(color))
                swatch.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    if (index == selectedColor) setStroke(dp(context, 3), ringColor)
                }
            }
        }

        repeat(IconPalette.colors.size) { index ->
            val swatch = TextView(context).apply {
                gravity = Gravity.CENTER
                textSize = 18f
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedColor = index
                    updateSwatches()
                    updatePreview()
                }
            }
            val size = dp(context, 40)
            val params = GridLayout.LayoutParams().apply {
                width = size
                height = size
                setMargins(
                    dp(context, 6),
                    dp(context, 4),
                    dp(context, 6),
                    dp(context, 4)
                )
            }
            binding.colorGrid.addView(swatch, params)
            swatches.add(swatch)
        }

        binding.etName.doAfterTextChanged { updatePreview() }
        updateSwatches()
        updatePreview()

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.add_bookmark)
            .setView(binding.root)
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                onSave(currentName(), selectedColor)
                dialog.dismiss()
            }
        }
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        binding.etName.requestFocus()
        binding.etName.setSelection(binding.etName.text?.length ?: 0)
    }

    fun showList(
        context: Context,
        bookmarks: List<Bookmark>,
        libraryName: (libId: String) -> String,
        onOpen: (Bookmark) -> Unit
    ) {
        if (bookmarks.isEmpty()) return

        val binding = DialogBookmarksBinding.inflate(LayoutInflater.from(context))
        val visibleRows = bookmarks.size.coerceIn(1, 6)
        binding.bookmarkList.layoutParams.height = dp(context, visibleRows * 64 + 8)

        lateinit var dialog: AlertDialog
        lateinit var adapter: BookmarkAdapter

        adapter = BookmarkAdapter(
            context = context,
            bookmarks = bookmarks.toMutableList(),
            libraryName = libraryName,
            onOpen = { bookmark ->
                dialog.dismiss()
                onOpen(bookmark)
            },
            onDelete = { bookmark ->
                confirmDelete(context, bookmark) {
                    Bookmarks.remove(context, bookmark)
                    adapter.remove(bookmark)
                    Toast.makeText(context, R.string.bookmark_deleted, Toast.LENGTH_SHORT).show()
                    if (adapter.itemCount == 0) dialog.dismiss()
                }
            }
        )

        binding.bookmarkList.layoutManager = LinearLayoutManager(context)
        binding.bookmarkList.adapter = adapter

        dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.bookmarks)
            .setView(binding.root)
            .setNegativeButton(R.string.close, null)
            .create()
        dialog.show()
    }

    private fun confirmDelete(
        context: Context,
        bookmark: Bookmark,
        onConfirm: () -> Unit
    ) {
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.delete_bookmark_title)
            .setMessage(bookmark.title.ifBlank { bookmark.path })
            .setPositiveButton(R.string.delete) { _, _ -> onConfirm() }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private class BookmarkAdapter(
        private val context: Context,
        private val bookmarks: MutableList<Bookmark>,
        private val libraryName: (libId: String) -> String,
        private val onOpen: (Bookmark) -> Unit,
        private val onDelete: (Bookmark) -> Unit
    ) : RecyclerView.Adapter<BookmarkAdapter.Holder>() {

        class Holder(val binding: ItemBookmarkBinding) :
            RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): Holder {
            val binding = ItemBookmarkBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false
            )
            return Holder(binding)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val bookmark = bookmarks[position]
            val name = bookmark.title.ifBlank { bookmark.path }
            val colorIndex = if (bookmark.colorIndex >= 0) {
                bookmark.colorIndex
            } else {
                IconPalette.defaultIndex(name)
            }
            val color = IconPalette.colorAt(colorIndex)
            val url = "${libraryName(bookmark.libId)} / ${bookmark.path}"

            holder.binding.tvIcon.text = IconPalette.initialOf(name)
            holder.binding.tvIcon.setTextColor(contentColor(color))
            holder.binding.tvIcon.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 12).toFloat()
                setColor(color)
            }
            holder.binding.tvName.text = name
            holder.binding.tvUrl.text = url
            holder.binding.root.contentDescription = "$name, $url"
            holder.binding.root.setOnClickListener { onOpen(bookmark) }
            holder.binding.root.setOnLongClickListener {
                onDelete(bookmark)
                true
            }
        }

        override fun getItemCount(): Int = bookmarks.size

        fun remove(bookmark: Bookmark) {
            val index = bookmarks.indexOfFirst {
                it.libId == bookmark.libId && it.path == bookmark.path
            }
            if (index >= 0) {
                bookmarks.removeAt(index)
                notifyItemRemoved(index)
            }
        }
    }
}

private fun dp(context: Context, value: Int): Int =
    (value * context.resources.displayMetrics.density).roundToInt()

private fun isNight(context: Context): Boolean =
    (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

private fun contentColor(background: Int): Int =
    if (Color.luminance(background) > 0.55f) Color.BLACK else Color.WHITE
