package com.music.myusiq.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.fragment.app.Fragment
import com.google.android.material.textfield.TextInputEditText
import com.music.myusiq.R
import com.music.myusiq.utils.AppLog
import com.music.myusiq.utils.BugRedactor
import com.music.myusiq.utils.BugReportText
import com.music.myusiq.utils.CrashLog
import java.io.File

/**
 * Report a bug: a redacted, editable preview, then the system share sheet or
 * the website report page. The app sends nothing itself and works offline.
 */
class BugReportFragment : Fragment(R.layout.fragment_bug_report) {

    private var logText: String = ""
    private var reportText: String = ""
    private var redactionLine: String = ""

    @SuppressLint("SetTextI18n")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val header = view.findViewById<View>(R.id.bugReportHeader)
        header.findViewById<TextView>(R.id.tvHeaderTitle).setText(R.string.report_bug_title)
        header.findViewById<TextView>(R.id.tvHeaderSubtitle).visibility = View.GONE
        header.findViewById<View>(R.id.btnBack).apply {
            visibility = View.VISIBLE
            setOnClickListener { requireActivity().onBackPressedDispatcher.onBackPressed() }
        }

        reportText = buildReport()
        view.findViewById<TextInputEditText>(R.id.etBugReport).setText(reportText)
        view.findViewById<TextView>(R.id.tvRedaction).text = redactionLine

        view.findViewById<View>(R.id.btnShareReport).setOnClickListener { shareReport() }
        view.findViewById<View>(R.id.btnOpenReportPage).setOnClickListener { openReportPage() }
    }

    private fun buildReport(): String {
        val context = requireContext()
        val info = try {
            context.packageManager.getPackageInfo(context.packageName, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
        val crash = CrashLog.pending?.takeIf { it.isNotBlank() }
        val redaction = BugRedactor.redact(crash ?: AppLog.snapshot())
        logText = redaction.text
        redactionLine = redaction.summaryLine()
        return BugReportText.build(
            appVersion = info?.versionName ?: getString(R.string.report_bug_unknown),
            versionCode = info?.let { PackageInfoCompat.getLongVersionCode(it) } ?: 0L,
            androidVersion = Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")",
            deviceModel = (Build.MANUFACTURER + " " + Build.MODEL).trim(),
            log = redaction.text,
            logSource = if (crash != null) "the crash file" else "the app log buffer",
            redaction = redaction,
        )
    }

    @SuppressLint("UnsafeImplicitIntentLaunch")
    private fun shareReport() {
        val view = view ?: return
        val edited = view.findViewById<TextInputEditText>(R.id.etBugReport)?.text?.toString().orEmpty()
        val text = edited.ifBlank { reportText }

        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, getString(R.string.report_bug_subject))
            putExtra(Intent.EXTRA_TEXT, text)
            writeLogFile(text)?.let { file ->
                val uri = FileProvider.getUriForFile(
                    requireContext(),
                    requireContext().packageName + ".fileprovider",
                    file,
                )
                putExtra(Intent.EXTRA_STREAM, uri)
                // Some share targets read the URI from the clip data only.
                clipData = android.content.ClipData.newRawUri("Myusiq log", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        try {
            startActivity(Intent.createChooser(intent, getString(R.string.report_bug_share_chooser)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.report_bug_no_app, Toast.LENGTH_LONG).show()
        }
    }

    /** The log as a `.txt` attachment, so a reader gets the same text the user saw. */
    private fun writeLogFile(content: String = reportText): File? = try {
        val dir = File(requireContext().cacheDir, "bug_reports")
        dir.mkdirs()
        File(dir, "myusiq-log.txt").apply {
            writeText(content.ifBlank { getString(R.string.report_bug_no_log) })
        }
    } catch (_: Exception) {
        null
    }

    @SuppressLint("UnsafeImplicitIntentLaunch")
    private fun openReportPage() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPORT_PAGE_URL)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.report_bug_no_app, Toast.LENGTH_LONG).show()
        }
    }

    private companion object {
        const val REPORT_PAGE_URL = "https://myusiq.vercel.app/report"
    }
}
