package com.dualcam

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.dualcam.core.session.AuthMethod
import com.dualcam.core.session.ConnectTarget
import com.dualcam.core.session.ControllerClient
import com.dualcam.core.session.Endpoint
import com.dualcam.core.session.HostServer
import com.dualcam.core.session.LinkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Pairing with the typed code, with the cryptography of this Android version and without the camera. */
@RunWith(AndroidJUnit4::class)
class TypedCodeTest {
    @Test fun pairsWithTheTypedCode(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val host = HostServer(scope, "Primary", preferredPort = 0)
        val port = host.start()!!
        val client = ControllerClient(scope, "test-client", "Secondary", {}, { emptyList() })
        try {
            val from = SystemClock.elapsedRealtime()
            client.connect(ConnectTarget(listOf(Endpoint("127.0.0.1", port)), AuthMethod.CODE, host.offer.value.manualCode))
            val end = withTimeout(75_000) { client.state.first { it is LinkState.Connected || it is LinkState.Ended } }
            Log.i("E2E", "typed code: $end after ${SystemClock.elapsedRealtime() - from} ms")
            assertTrue("$end", end is LinkState.Connected)
        } finally {
            client.disconnect()
            host.stop()
            scope.cancel()
        }
    }
}
