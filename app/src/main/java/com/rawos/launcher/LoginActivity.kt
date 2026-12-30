package com.rawos.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

/** Where Spotify sends the user back after signing in. Shows nothing. */
class LoginActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val back = intent?.data
        val app = applicationContext
        if (back != null) Thread {
            val spotify = Spotify(app)
            val ok = try { spotify.finish(back) } catch (e: Exception) { false }
            android.os.Handler(mainLooper).post { Toast.makeText(app, if (ok) R.string.sp_ok else R.string.sp_failed, Toast.LENGTH_LONG).show() }
            if (ok) Spotify.onChange()
            if (ok) try { if (spotify.sync(force = true)) Spotify.onChange() } catch (e: Exception) { android.util.Log.w("RawOs", "library", e) }
        }.start()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}
