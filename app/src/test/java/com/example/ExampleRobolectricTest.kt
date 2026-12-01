package com.example

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.FileCategory
import com.example.ui.SelectiveSaveSheet
import com.example.ui.theme.SyncVaultTheme
import com.example.util.FileBridgeUtils
import com.example.util.StagedLocalFile
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xxhdpi") // Android 14 standard phone viewport
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun appNameMatchesSyncVault() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("SyncVault", context.getString(R.string.app_name))
    }

    @Test
    fun android14MainActivityLaunchesWithoutCrash() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        assertNotNull(activity)
        controller.pause().stop().destroy()
    }

    @Test
    fun android14ShowsFirebaseSetupScreenWhenConfigMissingInsteadOfCrashing() {
        composeRule.setContent {
            SyncVaultTheme {
                AppContent(firebaseReadyOverride = false)
            }
        }
        composeRule.onNodeWithTag("firebase_setup_required_screen").assertIsDisplayed()
    }

    @Test
    fun android14SelectiveSaveSheetOnlySavesExplicitlyTickedFiles() {
        val loaded = listOf(
            StagedLocalFile("f1", Uri.parse("content://docs/1"), "AdmitCard.pdf", "SSC/AdmitCard.pdf", "application/pdf", 120_000L, FileCategory.PDF),
            StagedLocalFile("f2", Uri.parse("content://docs/2"), "RandomScreenshot.png", "SSC/RandomScreenshot.png", "image/png", 80_000L, FileCategory.IMAGE),
            StagedLocalFile("f3", Uri.parse("content://docs/3"), "UnusedBackup.pdf", "SSC/UnusedBackup.pdf", "application/pdf", 95_000L, FileCategory.PDF)
        )
        var savedSelection: List<StagedLocalFile> = emptyList()

        composeRule.setContent {
            SyncVaultTheme {
                SelectiveSaveSheet(
                    sourceTitle = "Folder Files (3)",
                    files = loaded,
                    defaultChecked = false,
                    driveConnected = true,
                    isSaving = false,
                    onConfirmSave = { chosen, _, _, _ -> savedSelection = chosen },
                    onDismiss = {}
                )
            }
        }

        // Starts with ZERO files ticked so no unwanted files can be saved
        composeRule.onNodeWithTag("confirm_selective_save_button").assertIsNotEnabled()

        // Tick ONLY AdmitCard.pdf and click Save Selected
        composeRule.onNodeWithTag("staged_file_row_f1").performClick()
        composeRule.onNodeWithTag("confirm_selective_save_button").assertIsEnabled().performClick()

        assertEquals(1, savedSelection.size)
        assertEquals("AdmitCard.pdf", savedSelection.first().name)
    }

    @Test
    fun portalBaseUrlNormalizationRejectsUnsafeSchemes() {
        assertEquals(
            "https://bossnik9076-stack.github.io/files-share-app/",
            FileBridgeUtils.normalizePortalBaseUrl("https://bossnik9076-stack.github.io/files-share-app")
        )
        assertEquals(
            "https://bossnik9076-stack.github.io/files-share-app/",
            FileBridgeUtils.normalizePortalBaseUrl("bossnik9076-stack.github.io/files-share-app?x=1#y")
        )
        assertNull(FileBridgeUtils.normalizePortalBaseUrl("http://localhost:8080/"))
        assertNull(FileBridgeUtils.normalizePortalBaseUrl("javascript:alert(1)"))
    }

    @Test
    fun directChromeConnectUrlEncodesFragmentAndFirebaseConfig() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApiKey("test-api-key")
                    .setApplicationId("1:123456:android:abcdef")
                    .setProjectId("test-project-id")
                    .build()
            )
        }

        val url = FileBridgeUtils.buildPcConnectUrl(
            context = context,
            deviceId = "pc_home_1",
            pairingCode = "482910",
            accountEmail = "user@example.com",
            overrideBaseUrl = "https://bossnik9076-stack.github.io/files-share-app"
        )

        assertNotNull(url)
        val nonNullUrl = url!!
        assertTrue(nonNullUrl.startsWith("https://bossnik9076-stack.github.io/files-share-app/#"))
        val fragment = nonNullUrl.substringAfter("#")
        val fakeUri = Uri.parse("https://example.com/?$fragment")
        assertEquals("pc_home_1", fakeUri.getQueryParameter("deviceId"))
        assertEquals("482910", fakeUri.getQueryParameter("pair"))
        assertEquals("user@example.com", fakeUri.getQueryParameter("email"))

        val cfgParam = fakeUri.getQueryParameter("cfg")
        assertNotNull(cfgParam)
        val decodedJson = String(
            Base64.decode(cfgParam, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING),
            Charsets.UTF_8
        )
        val json = JSONObject(decodedJson)
        assertTrue(json.getString("apiKey").isNotBlank())
        assertTrue(json.getString("projectId").isNotBlank())
        assertTrue(json.getString("appId").isNotBlank())
        assertTrue(json.getString("databaseId").isNotBlank())
    }
}
