package com.example

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.ui.components.SapphireMicOrb
import com.example.ai.AiActivityState

/** Public wake feedback only; no private content or capture over keyguard. */
class WakeOrbActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Column(Modifier.fillMaxSize().background(Color.Black), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    SapphireMicOrb(rawAmplitude = 0f, listeningState = AiActivityState.STANDBY, pureOrb = true, orbSize = 260.dp, onOrbClick = { openAfterUnlock() })
                    Spacer(Modifier.height(24.dp))
                    Text("Hey JARVIS detected", color = Color(0xFFE8F4FF))
                    Button(onClick = { openAfterUnlock() }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF164DB5), contentColor = Color.White)) { Text("Unlock to continue") }
                    TextButton(onClick = { finish() }) { Text("Dismiss") }
                }
            }
        }
    }
    private fun openAfterUnlock() {
        val km = getSystemService(KeyguardManager::class.java)
        fun open() {
            if (km.isDeviceLocked) return
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_START_LISTENING, true))
            finish()
        }
        if (!km.isDeviceLocked) open()
        else if (Build.VERSION.SDK_INT >= 26) km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() { if (!isFinishing) open() }
        })
    }
}
