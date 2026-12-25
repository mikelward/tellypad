package tv.tellypad

import android.net.IpPrefix
import android.view.inputmethod.InputMethodManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import tv.tellypad.apps.LanCandidate
import tv.tellypad.apps.coversEverything
import tv.tellypad.apps.pickLanAddress
import tv.tellypad.ui.KeyEntry
import tv.tellypad.ui.QrCodeEncoder
import tv.tellypad.ui.TellypadTheme
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = RobolectricDeviceQualifiers.Television1080p)
class PhoneKeyEntryTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `QrCodeEncoder encodes non-empty URLs and rejects blank strings`() {
        assertNull(QrCodeEncoder.encode("   "))
        val matrix = QrCodeEncoder.encode("http://192.168.1.25:43210/abc123")
        assertNotNull(matrix)
        assertTrue(matrix!!.size >= 21)
    }

    @Test
    fun `pickLanAddress picks site-local IPv4 on Wi-Fi and ignores VPN`() {
        val vpn = InetAddress.getByName("10.64.0.2")
        val lan = InetAddress.getByName("192.168.0.155")
        val picked = pickLanAddress(
            listOf(
                LanCandidate(isHomeNetwork = true, isVpn = true, addresses = listOf(vpn)),
                LanCandidate(isHomeNetwork = true, isVpn = false, addresses = listOf(lan)),
            ),
        )
        assertNotNull(picked)
        assertTrue(picked!!.hostAddress == "192.168.0.155")
    }

    @Test
    fun `only a VPN that carries everything counts as in the way`() {
        val everyIpv4 = IpPrefix(InetAddress.getByName("0.0.0.0"), 0)
        val everyIpv6 = IpPrefix(InetAddress.getByName("::"), 0)
        assertTrue(coversEverything(listOf(everyIpv4, everyIpv6)))
        assertFalse(coversEverything(listOf(IpPrefix(InetAddress.getByName("100.64.0.0"), 10), IpPrefix(InetAddress.getByName("fd7a:115c:a1e0::"), 48))))
        assertTrue(coversEverything(listOf(everyIpv4)))
        assertFalse(coversEverything(listOf(everyIpv6)))
    }

    @Test
    fun `KeyEntry says to turn off the VPN only when one is on`() {
        val url = "http://192.168.0.155:48123/AbCdEf123456"
        val hint = "If it won't load, turn off the TV's VPN and come back here."
        var vpnOn by mutableStateOf(false)
        compose.setContent {
            TellypadTheme {
                KeyEntry(
                    label = "Type or paste your TMDB key",
                    phoneUrl = url,
                    phoneQr = QrCodeEncoder.encode(url),
                    vpnOn = vpnOn,
                    onSave = {},
                )
            }
        }
        compose.onNodeWithText(hint).assertDoesNotExist()
        vpnOn = true
        compose.onNodeWithText(hint).assertIsDisplayed()
        compose.onRoot().captureRoboImage("src/test/snapshots/images/settings-key-entry-vpn.png")
    }

    @Test
    fun `KeyEntry shows QR code card and URL when phoneUrl is provided`() {
        val url = "http://192.168.0.155:48123/AbCdEf123456"
        compose.setContent {
            TellypadTheme {
                KeyEntry(
                    label = "Type or paste your TMDB key",
                    phoneUrl = url,
                    phoneQr = QrCodeEncoder.encode(url),
                    onSave = {},
                )
            }
        }
        compose.onNodeWithText("Send from your phone").assertIsDisplayed()
        compose.onNodeWithText(url).assertIsDisplayed()
        compose.onNodeWithContentDescription("QR code to paste from your phone").assertIsDisplayed()
        compose.onRoot().captureRoboImage("src/test/snapshots/images/settings-key-entry.png")
    }

    @Test
    fun `D-pad Down and OK reach and activate Save while QR code card is shown`() {
        var saved: String? = null
        val url = "http://192.168.0.155:48123/AbCdEf123456"
        compose.setContent {
            TellypadTheme {
                KeyEntry(
                    label = "Type or paste your TMDB key",
                    initial = "  abc123  ",
                    phoneUrl = url,
                    phoneQr = QrCodeEncoder.encode(url),
                    onSave = { saved = it },
                )
            }
        }
        compose.onNodeWithContentDescription("Type or paste your TMDB key").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.onNodeWithText("Save").assertIsFocused()
        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        assertEquals("abc123", saved)
    }

    @Test
    fun `keyboard stays hidden on open and opens when pressing OK on the text field`() {
        val imm = ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSystemService(InputMethodManager::class.java)
        val shadowImm = shadowOf(imm)
        val url = "http://192.168.0.155:48123/AbCdEf123456"
        compose.setContent {
            TellypadTheme {
                KeyEntry(
                    label = "Type or paste your TMDB key",
                    phoneUrl = url,
                    phoneQr = QrCodeEncoder.encode(url),
                    onSave = {},
                )
            }
        }
        compose.onNodeWithContentDescription("Type or paste your TMDB key").assertIsFocused()
        compose.waitForIdle()
        assertFalse(shadowImm.isSoftInputVisible)

        compose.onRoot().performKeyInput { pressKey(Key.DirectionCenter) }
        compose.waitForIdle()
        assertTrue(shadowImm.isSoftInputVisible)
    }
}
