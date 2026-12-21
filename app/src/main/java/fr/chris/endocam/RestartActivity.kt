package fr.chris.endocam

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/** Tourne dans un processus séparé : relance proprement l'appli après la fermeture de l'ancienne. */
class RestartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val next = packageManager.getLaunchIntentForPackage(packageName)
        next?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        Handler(Looper.getMainLooper()).postDelayed({
            if (next != null) startActivity(next)
            finish()
            Runtime.getRuntime().exit(0)
        }, 700)
    }
}

fun restartApp(activity: Activity) {
    activity.startActivity(Intent(activity, RestartActivity::class.java))
    activity.finish()
    Runtime.getRuntime().exit(0)
}
