package com.swan.offlinedocs.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.LayoutInflater
import android.view.WindowManager
import android.widget.GridLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doAfterTextChanged
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.swan.offlinedocs.R
import com.swan.offlinedocs.databinding.DialogAddBookmarkBinding
import com.swan.offlinedocs.databinding.DialogBookmarksBinding
import com.swan.offlinedocs.databinding.DialogCustomColorBinding
import com.swan.offlinedocs.databinding.ItemBookmarkBinding
import java.util.Locale
import kotlin.math.roundToInt

object BookmarkDialogs {

    fun showAdd(
        context: Context,
        libraryName: String,
        path: String,
        defaultName: String,
        onSave: (name: String, color: Int) -> Unit
    ) {
        val binding = DialogAddBookmarkBinding.inflate(LayoutInflater.from(context))
        val originalName = defaultName.ifBlank { path }
        binding.etName.setText(originalName)
        binding.tvUrl.text = "$libraryName / $path"

        var selectedNone = true
        var selectedIndex = 0
        var customColor: Int? = null
        var noneSwatch: TextView? = null
        var customSwatch: TextView? = null
        val paletteSwatches = ArrayList<TextView>(IconPalette.colors.size)

        val ringColor = if (isNight(context)) Color.WHITE else Color.BLACK
        val softBorder = if (isNight(context)) 0x66FFFFFF else 0x33808080
        val noneTextColor = if (isNight(context)) 0xFFDADCE0.toInt() else 0xFF5F6368.toInt()

        fun selectedStoredColor(): Int = when {
            selectedNone -> IconPalette.AUTO
            customColor != null -> customColor!!
            else -> IconPalette.colorAt(selectedIndex)
        }

        fun currentName(): String =
            binding.etName.text?.toString()?.trim().orEmpty().ifBlank { originalName }

        fun swatchDrawable(color: Int, selected: Boolean): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                when {
                    selected -> setStroke(dp(context, 3), ringColor)
                    IconPalette.isLight(color) -> setStroke(dp(context, 1), softBorder)
                }
            }

        fun noneSwatchDrawable(selected: Boolean): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(IconPalette.NEUTRAL)
                setStroke(
                    dp(context, if (selected) 2 else 1),
                    if (selected) ringColor else noneTextColor,
                    dp(context, 4).toFloat(),
                    dp(context, 3).toFloat()
                )
            }

        fun updatePreview() {
            val color = IconPalette.displayColor(selectedStoredColor())
            binding.tvPreview.text = IconPalette.initialOf(currentName())
            binding.tvPreview.setTextColor(IconPalette.contentColor(color))
            binding.tvPreview.background = IconPalette.iconBackground(
                color,
                dp(context, 16).toFloat(),
                context.resources.displayMetrics.density
            )
        }

        fun updateSwatches() {
            noneSwatch?.let { swatch ->
                swatch.setTextColor(noneTextColor)
                swatch.background = noneSwatchDrawable(selectedNone)
            }

            paletteSwatches.forEachIndexed { index, swatch ->
                val color = IconPalette.colorAt(index)
                val selected = !selectedNone && customColor == null && index == selectedIndex
                swatch.text = if (selected) "✓" else ""
                swatch.setTextColor(IconPalette.contentColor(color))
                swatch.background = swatchDrawable(color, selected)
            }

            customSwatch?.let { swatch ->
                val picked = customColor
                if (picked != null && !selectedNone) {
                    swatch.text = "✓"
                    swatch.setTextColor(IconPalette.contentColor(picked))
                    swatch.background = swatchDrawable(picked, true)
                } else {
                    val idle = if (isNight(context)) 0xFF3C4043.toInt() else 0xFFF1F3F4.toInt()
                    swatch.text = "+"
                    swatch.setTextColor(if (isNight(context)) Color.WHITE else 0xFF5F6368.toInt())
                    swatch.background = swatchDrawable(idle, false)
                }
            }
        }

        fun addToGrid(view: TextView) {
            val size = dp(context, 40)
            val params = GridLayout.LayoutParams().apply {
                width = size
                height = size
                setMargins(
                    dp(context, 5),
                    dp(context, 4),
                    dp(context, 5),
                    dp(context, 4)
                )
            }
            binding.colorGrid.addView(view, params)
        }

        noneSwatch = TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = 11f
            text = context.getString(R.string.bookmark_color_none_short)
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.bookmark_color_none)
            setOnClickListener {
                selectedNone = true
                customColor = null
                updateSwatches()
                updatePreview()
            }
        }
        addToGrid(noneSwatch!!)

        repeat(IconPalette.colors.size) { index ->
            val swatch = TextView(context).apply {
                gravity = Gravity.CENTER
                textSize = 18f
                isClickable = true
                isFocusable = true
                contentDescription = "${context.getString(R.string.bookmark_color)} ${index + 1}"
                setOnClickListener {
                    selectedNone = false
                    selectedIndex = index
                    customColor = null
                    updateSwatches()
                    updatePreview()
                }
            }
            addToGrid(swatch)
            paletteSwatches.add(swatch)
        }

        customSwatch = TextView(context).apply {
            gravity = Gravity.CENTER
            textSize = 22f
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.custom_color)
            setOnClickListener {
                showCustomColor(context, IconPalette.displayColor(selectedStoredColor())) { picked ->
                    selectedNone = false
                    customColor = picked
                    updateSwatches()
                    updatePreview()
                }
            }
        }
        addToGrid(customSwatch!!)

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
                onSave(currentName(), selectedStoredColor())
                dialog.dismiss()
            }
        }
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
        )
        dialog.show()
        binding.etName.requestFocus()
        binding.etName.setSelection(binding.etName.text?.length ?: 0)
    }

    fun showCustomColor(
        context: Context,
        initialColor: Int,
        onPick: (Int) -> Unit
    ) {
        val binding = DialogCustomColorBinding.inflate(LayoutInflater.from(context))
        val base = if (initialColor == IconPalette.AUTO) {
            IconPalette.colorAt(0)
        } else {
            initialColor
        }

        var red = Color.red(base)
        var green = Color.green(base)
        var blue = Color.blue(base)

        fun render() {
            val color = Color.rgb(red, green, blue)
            binding.tvCustomPreview.setTextColor(IconPalette.contentColor(color))
            binding.tvCustomPreview.background = IconPalette.iconBackground(
                color,
                dp(context, 16).toFloat(),
                context.resources.displayMetrics.density
            )
            binding.tvHex.text = String.format(Locale.US, "#%06X", color and 0xFFFFFF)
        }

        binding.seekRed.setOnSeekBarChangeListener(progressListener {
            red = it
            render()
        })
        binding.seekGreen.setOnSeekBarChangeListener(progressListener {
            green = it
            render()
        })
        binding.seekBlue.setOnSeekBarChangeListener(progressListener {
            blue = it
            render()
        })

        binding.seekRed.progress = red
        binding.seekGreen.progress = green
        binding.seekBlue.progress = blue
        render()

        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.custom_color)
            .setView(binding.root)
            .setPositiveButton(R.string.save) { _, _ ->
                onPick(Color.rgb(red, green, blue))
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    fun showList(
        context: Context,
        bookmarks: List<Bookmark>,
        libraryName: (libId: String) -> String,
        onOpen: (Bookmark) -> Unit
    ) {
        if (bookmarks.isEmpty()) return

        val binding = DialogBookmarksBinding.inflate(LayoutInflater.from(context))
        val rowHeight = dp(context, 64)
        val screenHeight = context.resources.displayMetrics.heightPixels
        val maxHeight = (screenHeight * 0.55f).toInt().coerceAtLeast(dp(context, 180))
        binding.bookmarkList.layoutParams.height =
            (bookmarks.size * rowHeight + dp(context, 8)).coerceAtMost(maxHeight)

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
            val color = IconPalette.displayColor(bookmark.color)
            val url = "${libraryName(bookmark.libId)} / ${bookmark.path}"

            holder.binding.tvIcon.text = IconPalette.initialOf(name)
            holder.binding.tvIcon.setTextColor(IconPalette.contentColor(color))
            holder.binding.tvIcon.background = IconPalette.iconBackground(
                color,
                dp(context, 12).toFloat(),
                context.resources.displayMetrics.density
            )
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

private fun progressListener(onChange: (Int) -> Unit): SeekBar.OnSeekBarChangeListener =
    object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            onChange(progress)
        }

        override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

        override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
    }

private fun dp(context: Context, value: Int): Int =
    (value * context.resources.displayMetrics.density).roundToInt()

private fun isNight(context: Context): Boolean =
    (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
