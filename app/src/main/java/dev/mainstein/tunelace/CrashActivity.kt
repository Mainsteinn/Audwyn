package dev.mainstein.tunelace

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import dev.mainstein.tunelace.ui.MainActivity

/**
 * Shows the last crash report. Runs in its own process and uses plain framework views only, so it works even when
 * the rest of the app can't start.
 */
class CrashActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val report = CrashLog.read(this) ?: "No crash report was saved."
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 3, pad, pad * 2)
            setBackgroundColor(Color.WHITE)
            fitsSystemWindows = true
        }
        root.addView(TextView(this).apply {
            text = "Tunelace closed unexpectedly"
            textSize = 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(0xFF1F3A5F.toInt())
        })
        root.addView(TextView(this).apply {
            text = "Copy this report and send it to the developer so the problem can be fixed."
            textSize = 14f
            setTextColor(0xFF6B7686.toInt())
            setPadding(0, pad / 2, 0, pad)
        })
        root.addView(ScrollView(this).apply {
            setBackgroundColor(0xFFF4F6FA.toInt())
            addView(TextView(this@CrashActivity).apply {
                text = report
                textSize = 11f
                typeface = Typeface.MONOSPACE
                setTextColor(0xFF1E2430.toInt())
                setTextIsSelectable(true)
                setPadding(pad / 2, pad / 2, pad / 2, pad / 2)
            })
        }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END; setPadding(0, pad, 0, 0) }
        buttons.addView(Button(this).apply {
            text = "Copy report"
            setOnClickListener {
                getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Tunelace crash report", report))
                Toast.makeText(this@CrashActivity, "Copied", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        buttons.addView(Button(this).apply {
            text = "Restart"
            setOnClickListener {
                CrashLog.clear(this@CrashActivity)
                startActivity(Intent(this@CrashActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                finish()
            }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        root.addView(buttons)
        setContentView(root)
    }
}
