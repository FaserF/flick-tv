package app.flick.tv.ambilight

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.core.content.ContextCompat
import de.faserf.common.FaserfLogger

/**
 * Transparent no-history activity that requests a MediaProjection token and forwards it to
 * [ScreenCaptureService]. With `appops set <pkg> PROJECT_MEDIA allow`, Android TV auto-approves.
 */
class CapturePermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mpm = getSystemService(MediaProjectionManager::class.java)
        if (mpm == null) {
            FaserfLogger.w("Ambilight", "MediaProjectionManager unavailable")
            finish()
            return
        }
        runCatching {
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
        }.onFailure { err ->
            FaserfLogger.w("Ambilight", "Unable to start capture consent: ${err.message}")
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CAPTURE && resultCode == RESULT_OK && data != null) {
            val svc = Intent(this, ScreenCaptureService::class.java)
                .putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
                .putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
            runCatching { ContextCompat.startForegroundService(this, svc) }
                .onFailure { err -> FaserfLogger.w("Ambilight", "Failed to start capture service: ${err.message}") }
        } else {
            FaserfLogger.w("Ambilight", "Capture consent denied/cancelled (resultCode=$resultCode)")
        }
        finish()
    }

    companion object {
        private const val REQ_CAPTURE = 9401

        fun launch(context: Context) {
            val intent = Intent(context, CapturePermissionActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            runCatching { context.startActivity(intent) }
                .onFailure { err -> FaserfLogger.w("Ambilight", "Could not launch CapturePermissionActivity: ${err.message}") }
        }
    }
}
