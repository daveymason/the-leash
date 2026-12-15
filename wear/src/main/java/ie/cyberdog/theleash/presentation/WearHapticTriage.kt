package ie.cyberdog.theleash.presentation

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import ie.cyberdog.theleash.contract.AuditSeverity

object WearHapticTriage {
    private val cleanPattern = longArrayOf(0L, 45L)
    private val cleanAmplitudes = intArrayOf(0, 140)

    private val warnPattern = longArrayOf(0L, 65L, 80L, 65L)
    private val warnAmplitudes = intArrayOf(0, 200, 0, 200)

    private val highPattern = longArrayOf(0L, 90L, 70L, 90L, 70L, 110L)
    private val highAmplitudes = intArrayOf(0, 255, 0, 255, 0, 255)

    fun vibrateDispatch(context: Context) {
        val vibrator = resolveVibrator(context) ?: return
        runCatching {
            vibrator.vibrate(VibrationEffect.createOneShot(25L, 100))
        }
    }

    fun vibrateForSeverity(context: Context, severity: AuditSeverity) {
        val vibrator = resolveVibrator(context) ?: return
        val effect = when (severity) {
            AuditSeverity.INFO, AuditSeverity.LOW ->
                VibrationEffect.createWaveform(cleanPattern, cleanAmplitudes, -1)

            AuditSeverity.MEDIUM ->
                VibrationEffect.createWaveform(warnPattern, warnAmplitudes, -1)

            AuditSeverity.HIGH, AuditSeverity.CRITICAL ->
                VibrationEffect.createWaveform(highPattern, highAmplitudes, -1)
        }
        runCatching {
            vibrator.vibrate(effect)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveVibrator(context: Context): Vibrator? {
        val appContext = context.applicationContext
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            appContext.getSystemService(Vibrator::class.java)
        }
        return vibrator?.takeIf { it.hasVibrator() }
    }
}
