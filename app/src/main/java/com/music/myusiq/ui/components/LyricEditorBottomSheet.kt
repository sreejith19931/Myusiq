package com.music.myusiq.ui.components

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.util.Locale
import com.music.myusiq.R
import com.music.myusiq.ui.viewmodels.PlaybackViewModel

class LyricEditorBottomSheet : BottomSheetDialogFragment() {
    private val viewModel: PlaybackViewModel by activityViewModels()

    private lateinit var tvSongTitle: TextView
    private lateinit var tvCurrentLinePrompt: TextView
    private lateinit var etLyricsText: TextInputEditText
    private lateinit var btnMarkTimestamp: MaterialButton
    private lateinit var btnPreviousLine: MaterialButton
    private lateinit var btnSaveLrc: MaterialButton
    private lateinit var btnCancel: MaterialButton

    private var currentLineIndex = 0

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        return inflater.inflate(R.layout.dialog_lyric_editor, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        tvSongTitle = view.findViewById(R.id.tvSongTitle)
        tvCurrentLinePrompt = view.findViewById(R.id.tvCurrentLinePrompt)
        etLyricsText = view.findViewById(R.id.etLyricsText)
        btnMarkTimestamp = view.findViewById(R.id.btnMarkTimestamp)
        btnPreviousLine = view.findViewById(R.id.btnPreviousLine)
        btnSaveLrc = view.findViewById(R.id.btnSaveLrc)
        btnCancel = view.findViewById(R.id.btnCancel)

        btnCancel.setOnClickListener { dismiss() }

        btnMarkTimestamp.setOnClickListener {
            markCurrentTimestamp()
        }

        // Stepping back re-opens the line just stamped, so a line synced too
        // early or too late can be corrected without scrolling and retyping.
        btnPreviousLine.setOnClickListener {
            stepBackOneLine()
        }

        btnSaveLrc.setOnClickListener {
            val content = etLyricsText.text?.toString() ?: ""
            val songPath = viewModel.currentPlayingSong.value?.path ?: ""
            if (content.isNotBlank() && songPath.isNotBlank()) {
                viewModel.saveLyrics(songPath, content)
                Toast.makeText(requireContext(), "Synced LRC saved!", Toast.LENGTH_SHORT).show()
                dismiss()
            } else {
                Toast.makeText(requireContext(), "Song path or lyrics empty", Toast.LENGTH_SHORT).show()
            }
        }

        setupObservers()
    }

    private fun markCurrentTimestamp() {
        val fullText = etLyricsText.text?.toString() ?: ""
        val rawLines = fullText.split("\n").toMutableList()

        if (rawLines.isEmpty() || currentLineIndex >= rawLines.size) {
            Toast.makeText(requireContext(), R.string.lyric_editor_all_synced, Toast.LENGTH_SHORT).show()
            return
        }

        val currentPositionMs = viewModel.currentPosition.value
        val minutes = (currentPositionMs / 1000) / 60
        val seconds = (currentPositionMs / 1000) % 60
        val hundredths = (currentPositionMs % 1000) / 10
        val timestampStr = String.format(Locale.US, "[%02d:%02d.%02d]", minutes, seconds, hundredths)

        val targetLine = rawLines[currentLineIndex].trim()
        val cleanText = if (targetLine.startsWith("[")) {
            targetLine.substringAfter("]")
        } else {
            targetLine
        }

        rawLines[currentLineIndex] = "$timestampStr $cleanText"
        val newText = rawLines.joinToString("\n")
        etLyricsText.setText(newText)

        // setText puts the caret back at the top of the field, so a long lyric
        // had to be scrolled to the same place after every line. Put the caret
        // at the end of the line just stamped instead.
        val caret = lineEndOffset(rawLines, currentLineIndex)
        etLyricsText.post {
            val textLength = etLyricsText.text?.length ?: 0
            etLyricsText.setSelection(caret.coerceIn(0, textLength))
            scrollToLine(currentLineIndex)
        }

        currentLineIndex++
        updatePrompt(rawLines)
    }

    /** Steps back to the line before the next one, so it can be stamped again. */
    private fun stepBackOneLine() {
        val lines = etLyricsText.text?.toString()?.split("\n").orEmpty()
        if (currentLineIndex == 0) {
            updatePrompt(lines)
            return
        }
        currentLineIndex--
        updatePrompt(lines)
        val caret = lineEndOffset(lines, currentLineIndex)
        etLyricsText.post {
            val textLength = etLyricsText.text?.length ?: 0
            etLyricsText.setSelection(caret.coerceIn(0, textLength))
            scrollToLine(currentLineIndex)
        }
    }

    private fun updatePrompt(lines: List<String>) {
        tvCurrentLinePrompt.text = if (currentLineIndex < lines.size) {
            getString(R.string.lyric_editor_next_line, lines[currentLineIndex].trim())
        } else {
            getString(R.string.lyric_editor_all_synced)
        }
    }

    /** Character offset of the end of [index] inside the joined text. */
    private fun lineEndOffset(lines: List<String>, index: Int): Int {
        if (index !in lines.indices) return 0
        var offset = lines[index].length
        for (i in 0 until index) offset += lines[i].length + 1
        return offset
    }

    /** Keeps the edited line inside the field instead of leaving it above the fold. */
    private fun scrollToLine(index: Int) {
        val layout = etLyricsText.layout ?: return
        if (index < 0 || index >= layout.lineCount) return
        val target = (layout.getLineTop(index) - etLyricsText.height / 3).coerceAtLeast(0)
        etLyricsText.scrollTo(0, target)
    }

    private fun setupObservers() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.currentPlayingSong.collectLatest { song ->
                        if (song != null) {
                            tvSongTitle.text = "${song.title} - ${song.artist}"
                            val existingLyrics = viewModel.getLyricsForSong(song.path)
                            if (!existingLyrics.isNullOrBlank() && etLyricsText.text.isNullOrBlank()) {
                                etLyricsText.setText(existingLyrics)
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val TAG = "LyricEditorBottomSheet"
        fun newInstance() = LyricEditorBottomSheet()
    }
}
