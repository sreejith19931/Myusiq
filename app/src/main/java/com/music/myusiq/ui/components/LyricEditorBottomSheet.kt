package com.music.myusiq.ui.components

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.music.myusiq.R
import com.music.myusiq.ui.viewmodels.LyricsSaveOutcome
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.LyricEditorOps

class LyricEditorBottomSheet : BottomSheetDialogFragment() {
    private val viewModel: PlaybackViewModel by activityViewModels()

    private lateinit var tvSongTitle: TextView
    private lateinit var tvCurrentLinePrompt: TextView
    private lateinit var etLyricsText: TextInputEditText
    private lateinit var btnMarkTimestamp: MaterialButton
    private lateinit var btnPreviousLine: MaterialButton
    private lateinit var btnSaveLrc: MaterialButton
    private lateinit var btnCancel: MaterialButton
    private lateinit var btnImportLrc: MaterialButton
    private lateinit var btnShareLrc: MaterialButton

    private var currentLineIndex = 0
    private var editingSongPath: String? = null
    private var editingSongTitle: String? = null

    /** SAF import: reads a .lrc/.txt file the user picks, no storage permission. */
    private val importLrcLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            val ctx = context?.applicationContext ?: return@registerForActivityResult
            viewLifecycleOwner.lifecycleScope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                if (!isAdded) return@launch
                if (text.isNullOrBlank()) {
                    Toast.makeText(requireContext(), R.string.lyric_editor_import_failed, Toast.LENGTH_LONG).show()
                } else {
                    etLyricsText.setText(text)
                    currentLineIndex = 0
                    updatePrompt(text.split("\n"))
                    etLyricsText.post {
                        val len = etLyricsText.text?.length ?: 0
                        etLyricsText.setSelection(len.coerceIn(0, len))
                    }
                    Toast.makeText(requireContext(), R.string.lyric_editor_import_done, Toast.LENGTH_SHORT).show()
                }
            }
        }

    /** SAF export: writes the current text to a .lrc document the user picks. */
    private val shareLrcLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
            if (uri == null) return@registerForActivityResult
            val ctx = context?.applicationContext ?: return@registerForActivityResult
            val content = etLyricsText.text?.toString() ?: ""
            viewLifecycleOwner.lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(content.toByteArray(Charsets.UTF_8))
                        } != null
                    }.getOrDefault(false)
                }
                if (!isAdded) return@launch
                Toast.makeText(
                    requireContext(),
                    if (ok) R.string.lyric_editor_share_done else R.string.lyric_editor_share_failed,
                    if (ok) Toast.LENGTH_SHORT else Toast.LENGTH_LONG,
                ).show()
            }
        }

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
        btnImportLrc = view.findViewById(R.id.btnImportLrc)
        btnShareLrc = view.findViewById(R.id.btnShareLrc)

        btnCancel.setOnClickListener { dismiss() }

        btnImportLrc.setOnClickListener {
            importLrcLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*"))
        }
        btnShareLrc.setOnClickListener {
            val content = etLyricsText.text?.toString() ?: ""
            if (content.isBlank()) {
                Toast.makeText(requireContext(), R.string.lyric_editor_empty, Toast.LENGTH_SHORT).show()
            } else {
                val base = viewModel.currentPlayingSong.value?.title
                    ?.replace(Regex("""[\\/:*?"<>|]"""), "_")
                    ?.takeIf { it.isNotBlank() } ?: "lyrics"
                shareLrcLauncher.launch("$base.lrc")
            }
        }

        // Line-level editing: a tap puts the cursor on a line and the stamp
        // button timestamps that line, not a blind running counter.
        etLyricsText.setOnClickListener {
            updatePrompt(etLyricsText.text?.toString()?.split("\n").orEmpty())
        }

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
            // Always save to the song this editor was opened for, even if
            // playback moved to another track while the sheet was open.
            val songPath = editingSongPath ?: viewModel.currentPlayingSong.value?.path ?: ""
            if (content.isNotBlank() && songPath.isNotBlank()) {
                btnSaveLrc.isEnabled = false
                viewLifecycleOwner.lifecycleScope.launch {
                    val outcome = viewModel.saveLyricsWithOutcome(songPath, content)
                    if (!isAdded) return@launch
                    btnSaveLrc.isEnabled = true
                    Toast.makeText(
                        requireContext(),
                        saveMessage(outcome),
                        if (outcome.fullySaved) Toast.LENGTH_SHORT else Toast.LENGTH_LONG,
                    ).show()
                    if (outcome.anySaved) {
                        parentFragmentManager.setFragmentResult(
                            RESULT_LYRICS_SAVED,
                            Bundle().apply { putString(ARG_SONG_PATH, songPath) },
                        )
                        dismiss()
                    }
                }
            } else {
                Toast.makeText(requireContext(), R.string.lyric_editor_empty, Toast.LENGTH_SHORT).show()
            }
        }

        setupObservers()
    }

    /** Says what really reached the disk instead of one blanket success toast. */
    private fun saveMessage(outcome: LyricsSaveOutcome): String = when {
        !outcome.anySaved -> getString(R.string.lyric_editor_save_failed)
        outcome.fullySaved -> getString(R.string.lyric_editor_saved_full)
        outcome.savedForPlayback && (outcome.sidecarSaved || outcome.tagSaved) ->
            getString(R.string.lyric_editor_saved_partial)
        else -> getString(R.string.lyric_editor_saved_library_only)
    }

    private fun markCurrentTimestamp() {
        val fullText = etLyricsText.text?.toString() ?: ""
        val rawLines = fullText.split("\n")
        val index = LyricEditorOps.lineIndexAt(fullText, etLyricsText.selectionStart.coerceAtLeast(0))
        if (index !in rawLines.indices) {
            Toast.makeText(requireContext(), R.string.lyric_editor_all_synced, Toast.LENGTH_SHORT).show()
            return
        }

        val timestampMs = viewModel.currentPosition.value.toLong()
        val newText = LyricEditorOps.stampLine(fullText, index, timestampMs)
        val stampedLines = newText.split("\n")
        etLyricsText.setText(newText)

        // Keep the caret on the stamped line, so the next line can be tapped
        // or the line can be corrected without scrolling back to the top.
        currentLineIndex = index
        val caret = lineEndOffset(stampedLines, index)
        etLyricsText.post {
            val textLength = etLyricsText.text?.length ?: 0
            etLyricsText.setSelection(caret.coerceIn(0, textLength))
            scrollToLine(index)
            updatePrompt(stampedLines)
        }
    }

    /** Moves to the line above the cursor so it can be stamped or corrected. */
    private fun stepBackOneLine() {
        val text = etLyricsText.text?.toString() ?: ""
        val lines = text.split("\n")
        val index = LyricEditorOps.lineIndexAt(text, etLyricsText.selectionStart.coerceAtLeast(0))
        val target = (index - 1).coerceAtLeast(0)
        currentLineIndex = target
        val start = LyricEditorOps.lineStartOffset(text, target)
        val end = (start + lines[target].length).coerceAtMost(text.length)
        etLyricsText.post {
            etLyricsText.requestFocus()
            etLyricsText.setSelection(start.coerceIn(0, text.length), end.coerceIn(start, text.length))
            scrollToLine(target)
            updatePrompt(lines)
        }
    }

    private fun updatePrompt(lines: List<String>) {
        val text = etLyricsText.text?.toString() ?: lines.joinToString("\n")
        val idx = LyricEditorOps.lineIndexAt(text, etLyricsText.selectionStart.coerceAtLeast(0))
        tvCurrentLinePrompt.text = if (idx in lines.indices) {
            getString(
                R.string.lyric_editor_cursor_line,
                idx + 1,
                LyricEditorOps.stripTimestamp(lines[idx]).ifBlank { "…" },
            )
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
                        if (song != null && editingSongPath == null) {
                            editingSongPath = song.path
                            editingSongTitle = "${song.title} - ${song.artist}"
                            tvSongTitle.text = editingSongTitle
                            val existingLyrics = viewModel.getLyricsForSong(song.path)
                            if (!existingLyrics.isNullOrBlank() && etLyricsText.text.isNullOrBlank()) {
                                etLyricsText.setText(existingLyrics)
                                updatePrompt(existingLyrics.split("\n"))
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val TAG = "LyricEditorBottomSheet"
        const val RESULT_LYRICS_SAVED = "lyrics_saved"
        const val ARG_SONG_PATH = "song_path"
        fun newInstance() = LyricEditorBottomSheet()
    }
}
