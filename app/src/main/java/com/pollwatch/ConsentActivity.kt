package com.pollwatch

import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/** Invisible: asks Android for screen-capture consent, hands the answer to the service, closes. */
class ConsentActivity : ComponentActivity() {
    private val ask = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val svc = Intent(this, WatchService::class.java)
        if (r.resultCode == RESULT_OK && r.data != null) {
            svc.action = WatchService.ACTION_CONSENT
            svc.putExtra(WatchService.EXTRA_CODE, r.resultCode)
            svc.putExtra(WatchService.EXTRA_DATA, r.data)
        } else {
            svc.action = WatchService.ACTION_DENIED
        }
        startService(svc)
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            // The whole screen, so the dialog is a single "Start" tap and it works for the app or the browser.
            val intent = if (Build.VERSION.SDK_INT >= 34)
                mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
            else mpm.createScreenCaptureIntent()
            ask.launch(intent)
        }
    }
}
