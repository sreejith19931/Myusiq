package com.music.myusiq.ui

import android.app.Activity
import android.content.IntentSender
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import com.music.myusiq.R
import com.music.myusiq.domain.models.Song
import com.music.myusiq.ui.viewmodels.PlaybackViewModel
import com.music.myusiq.utils.BatchRenameManager
import com.music.myusiq.utils.BatchRenamePlanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F3: preview safe file names made from the tags and rename them in one pass.
 * The rename records an undo list, and Android 11+ asks for write consent
 * through MediaStore before any file is touched.
 */
class BatchRenameFragment : Fragment(R.layout.fragment_batch_rename) {

    private val viewModel: PlaybackViewModel by activityViewModels()

    private lateinit var tvSummary: TextView
    private lateinit var btnApply: com.google.android.material.button.MaterialButton
    private lateinit var btnUndo: com.google.android.material.button.MaterialButton
    private lateinit var listHost: LinearLayout

    private var plan: List<BatchRenamePlanner.PlanItem> = emptyList()
    private var pendingConsent: List<BatchRenamePlanner.PlanItem> = emptyList()

    private val writeConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            applyPlan(pendingConsent) { pendingConsent = emptyList() }
        } else {
            pendingConsent = emptyList()
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val header = view.findViewById<View>(R.id.renameHeader)
        header.findViewById<TextView>(R.id.tvHeaderTitle).text = getString(R.string.feature_batch_rename_title)
        header.findViewById<TextView>(R.id.tvHeaderSubtitle).visibility = View.GONE
        header.findViewById<View>(R.id.btnBack).apply {
            visibility = View.VISIBLE
            setOnClickListener { parentFragmentManager.popBackStack() }
        }

        tvSummary = view.findViewById(R.id.tvRenameSummary)
        btnApply = view.findViewById(R.id.btnRenameApply)
        btnUndo = view.findViewById(R.id.btnRenameUndo)
        listHost = view.findViewById(R.id.layoutRenameList)

        btnApply.setOnClickListener { onApplyClicked() }
        btnUndo.setOnClickListener { undoLast() }

        rebuildPreview()
    }

    private fun songsForRename(): List<Song> =
        viewModel.originalTrackList.ifEmpty { viewModel.songsLibrary.value }

    private fun rebuildPreview() {
        plan = BatchRenamePlanner.plan(songsForRename().map(BatchRenamePlanner::candidateOf))
        listHost.removeAllViews()
        val density = resources.displayMetrics.density
        if (plan.isEmpty()) {
            tvSummary.text = getString(R.string.feature_batch_rename_none)
            btnApply.isEnabled = false
            btnApply.text = getString(R.string.feature_batch_rename_header)
        } else {
            tvSummary.text = getString(R.string.feature_batch_rename_summary, plan.size)
            btnApply.isEnabled = true
            btnApply.text = getString(R.string.feature_batch_rename_apply, plan.size)
            plan.take(200).forEach { item ->
                val line = TextView(requireContext()).apply {
                    text = "${item.oldName}  →  ${item.newName}"
                    textSize = 13f
                    setPadding(0, (4 * density).toInt(), 0, (4 * density).toInt())
                    setTextColor(
                        com.music.myusiq.utils.ThemeUtils.getThemeColor(
                            requireContext(),
                            com.google.android.material.R.attr.colorOnSurface,
                        )
                    )
                }
                listHost.addView(line)
            }
        }
        updateUndoButton()
    }

    private fun updateUndoButton() {
        val pending = BatchRenameManager.pendingUndoCount(requireContext().applicationContext)
        btnUndo.isEnabled = pending > 0
        btnUndo.text = if (pending > 0) {
            getString(R.string.feature_batch_rename_undo, pending)
        } else {
            getString(R.string.feature_batch_rename_undo_none)
        }
    }

    private fun onApplyClicked() {
        if (plan.isEmpty()) {
            Toast.makeText(requireContext(), R.string.feature_batch_rename_none, Toast.LENGTH_SHORT).show()
            return
        }
        val items = plan
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val uris = items.map { item ->
                    android.content.ContentUris.withAppendedId(
                        android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        item.songId,
                    )
                }
                val intent: IntentSender = android.provider.MediaStore.createWriteRequest(
                    requireContext().contentResolver,
                    uris,
                ).intentSender
                pendingConsent = items
                writeConsentLauncher.launch(IntentSenderRequest.Builder(intent).build())
                return
            } catch (_: Exception) {
                // Fall through to the direct rename when consent cannot be requested.
            }
        }
        applyPlan(items) {}
    }

    private fun applyPlan(items: List<BatchRenamePlanner.PlanItem>, after: () -> Unit) {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { BatchRenameManager.apply(appContext, items) }
            after()
            if (!isAdded) return@launch
            val msg = if (result.failed.isEmpty()) {
                getString(R.string.feature_batch_rename_done, result.renamed.size)
            } else {
                getString(R.string.feature_batch_rename_partial, result.renamed.size, result.failed.size)
            }
            Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
            if (result.renamed.isNotEmpty()) viewModel.forceScanMediaLibrary(appContext)
            rebuildPreview()
        }
    }

    private fun undoLast() {
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) { BatchRenameManager.undoLast(appContext) }
            if (!isAdded) return@launch
            val msg = if (count > 0) {
                getString(R.string.feature_batch_rename_undo_done, count)
            } else {
                getString(R.string.feature_batch_rename_undo_none)
            }
            Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
            if (count > 0) viewModel.forceScanMediaLibrary(appContext)
            rebuildPreview()
        }
    }
}
