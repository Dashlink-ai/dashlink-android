package ai.dashlink.sdk

import android.content.Context
import com.android.installreferrer.api.InstallReferrerClient
import com.android.installreferrer.api.InstallReferrerStateListener
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal object PlayReferrer {
    fun readOnce(context: Context, timeoutMs: Long = 8_000): String? {
        val client = InstallReferrerClient.newBuilder(context).build()
        val latch = CountDownLatch(1)
        var referrer: String? = null
        try {
            client.startConnection(object : InstallReferrerStateListener {
                override fun onInstallReferrerSetupFinished(responseCode: Int) {
                    try {
                        if (responseCode == InstallReferrerClient.InstallReferrerResponse.OK) {
                            referrer = client.installReferrer?.installReferrer
                        }
                    } catch (_: Exception) {
                    } finally {
                        latch.countDown()
                    }
                }

                override fun onInstallReferrerServiceDisconnected() {
                    latch.countDown()
                }
            })
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            return null
        } finally {
            try {
                client.endConnection()
            } catch (_: Exception) {
            }
        }
        return referrer
    }
}
