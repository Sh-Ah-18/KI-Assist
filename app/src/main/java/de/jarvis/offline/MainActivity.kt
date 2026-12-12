package de.jarvis.offline

import android.os.*
import android.content.ComponentCallbacks2
import android.hardware.biometrics.BiometricPrompt
import android.hardware.biometrics.BiometricManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.*
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import de.jarvis.offline.ui.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity: ComponentActivity() {
    private val vm: JarvisViewModel by viewModels()
    private var authenticated by mutableStateOf(false)
    private var authenticating=false
    private var cancellation: CancellationSignal?=null
    fun lockEnabled()=getSharedPreferences("security",MODE_PRIVATE).getBoolean("appLock",false)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge(); authenticated=!lockEnabled()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                try {
                    vm.state.map { it.generating || it.recording || it.speaking }.distinctUntilChanged().collect { active ->
                        if (active) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                } finally {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }
        setContent {
            if(authenticated) JarvisScreen(vm)
            else MaterialTheme(colorScheme=darkColorScheme()) {
                Surface(Modifier.fillMaxSize()) { Column(Modifier.fillMaxSize(),verticalArrangement=Arrangement.Center,horizontalAlignment=Alignment.CenterHorizontally) {
                    Text("JARVIS · Gesperrt")
                    Button(onClick={unlock { authenticated=true }}) { Text("Entsperren") }
                } }
            }
        }
    }
    private fun unlock(success: ()->Unit) {
        if(authenticating) return
        authenticating=true
        val builder=BiometricPrompt.Builder(this).setTitle("JARVIS entsperren").setSubtitle("Private lokale Inhalte schützen")
        if(Build.VERSION.SDK_INT>=30) builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        else if(Build.VERSION.SDK_INT>=29) builder.setDeviceCredentialAllowed(true)
        else builder.setNegativeButton("Abbrechen",mainExecutor) { _,_ -> authenticating=false }
        cancellation=CancellationSignal()
        builder.build().authenticate(cancellation!!,mainExecutor,object: BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { authenticating=false;success() }
            override fun onAuthenticationError(errorCode: Int,errString: CharSequence) { authenticating=false }
        })
    }
    fun changeLock(enabled: Boolean,changed: (Boolean)->Unit) {
        unlock {
            getSharedPreferences("security",MODE_PRIVATE).edit().putBoolean("appLock",enabled).apply()
            authenticated=true;changed(enabled)
        }
    }
    override fun onStart() {
        super.onStart()
        vm.foreground()
    }
    override fun onStop() {
        super.onStop()
        val locked = lockEnabled()
        if (!isChangingConfigurations || locked) vm.background(releaseImmediately=locked)
        cancellation?.cancel()
        authenticating = false
        if(locked) authenticated=false
    }
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE) {
            vm.releaseModelForMemoryPressure()
        }
    }
    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        vm.releaseModelForMemoryPressure()
    }
}
