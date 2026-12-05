package com.psyrob.suite.app

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Renders the main screens to build/shots so they can be looked at without a phone (budget phone size by default). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h780dp-xhdpi")
class ScreensTest {
    companion object {
        const val A1 = "0x9F3c2B71c04e5B6aA2d1E8f4C5b7a90D3e61F2a4"
        const val A2 = "0x41aD07c9E2b8F53e6D1a4C7B90e2F8d65A3b1C07"
    }

    @get:Rule val rule = createAndroidComposeRule<MainActivity>()

    private fun prefs(theme: String, wallet: Boolean, mode: String = "miner") {
        val c = ApplicationProvider.getApplicationContext<Context>()
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("theme", theme).putInt("threads", 2).putString("mode", mode).putInt("agreed", if (wallet) Agreement.VERSION else 0).commit()
        val v = c.getSharedPreferences("vault", Context.MODE_PRIVATE).edit()
        if (wallet) v.putString("accounts", JSONArray()
            .put(JSONObject().put("name", "Main wallet").put("address", A1).put("kind", "phrase").put("index", 0))
            .put(JSONObject().put("name", "Miner key").put("address", A2).put("kind", "imported")).toString())
            .putBoolean("hasPhrase", true).putBoolean("backedUp", false).putInt("selected", 0)
        else v.clear()
        v.commit()
        c.getSharedPreferences("lock", Context.MODE_PRIVATE).edit().clear().commit()
        // singletons outlive a test in Robolectric: drop them and restart the activity so it reads these prefs
        WalletApi::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
        rule.activityRule.scenario.recreate()
    }

    private fun fakeAssets() = JSONObject().put("chainId", WalletData.PSYROB_CHAIN).put("address", A1).put("assets", JSONArray()
        .put(JSONObject().put("symbol", "PSY").put("name", "PSY").put("native", true).put("logo", "psy").put("balance", "1284.5307"))
        .put(JSONObject().put("symbol", "M-PSY").put("name", "Mini PSY").put("logo", "mpsy").put("address", WalletData.MPSY_ADDRESS).put("balance", "52000")))

    private fun shot(name: String) {
        rule.mainClock.advanceTimeBy(600)
        val v = rule.activity.window.decorView
        val img = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        rule.runOnUiThread { v.draw(android.graphics.Canvas(img)) }
        val dir = File("build/shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { img.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun shot2(name: String) { shot(name); shot(name) }

    private fun previews() {
        joinPreviewForTests = Triple(
            JSONObject("{\"registered\":false,\"mined\":\"37\",\"weeks\":\"2\",\"balance\":\"1284530700000000000000\",\"locked\":\"0\",\"vouches\":\"0\",\"ngo\":0,\"roleHolder\":false,\"vouchRules\":{\"minBlocks\":\"100\",\"minWeeks\":\"4\",\"bond\":\"1000000000000000000000\",\"cap\":\"10\"},\"vouchesMade\":[]}"),
            JSONArray("[{\"id\":0,\"term\":1,\"opens\":1793628000,\"closes\":1801403820,\"seats\":100,\"ballots\":3,\"voted\":false,\"weight\":\"0\",\"candidates\":[{\"address\":\"0x1111111111111111111111111111111111111111\",\"name\":\"Island Education Trust\",\"country\":\"Maldives\"},{\"address\":\"0x2222222222222222222222222222222222222222\",\"name\":\"Clean Water Trust\",\"country\":\"India\"}]}]"),
            JSONArray("[{\"address\":\"0x3333333333333333333333333333333333333333\",\"name\":\"Green Delta Relief\",\"country\":\"Bangladesh\",\"vouches\":2}]"))
        ngoPreviewForTests = JSONObject("{\"mined\":\"3\",\"registered\":true,\"minerName\":\"Island Education Trust\",\"nameVerified\":false,\"balance\":\"412000000000000000000\"," +
            "\"record\":{\"status\":1,\"name\":\"Island Education Trust\",\"country\":\"Maldives\",\"registration\":\"NGO-2019-0412\",\"dossierURI\":\"https://example.org/dossier.pdf\",\"dossierHash\":\"0x5f1c9e0a7b3d2c4e6f8091a2b3c4d5e6f708192a3b4c5d6e7f8091a2b3c4d5e6\",\"mintedAt\":1764900000,\"attestedAt\":0}," +
            "\"vouches\":3,\"mintFee\":\"100000000000000000000\",\"elected\":false,\"term\":1,\"rounds\":[{\"id\":0,\"term\":1,\"opens\":1793628000,\"closes\":1801403820,\"seats\":100,\"candidates\":2,\"standing\":false}],\"claims\":[],\"owed\":[]}")
    }

    private fun screens(theme: String) {
        rule.mainClock.autoAdvance = false
        previews()
        val m = rule.activity.model
        rule.runOnUiThread { m.theme = theme; m.locked = false; m.assets = fakeAssets(); m.reset("backup", mapOf("phrase" to "abandon ability able about above absent absorb abstract absurd abuse access accident")) }
        shot2("$theme-01-backup")
        rule.runOnUiThread { m.tab("wallet") }; shot2("$theme-02-wallet")
        rule.runOnUiThread { m.tab("mine") }; shot2("$theme-03-mine")
        rule.runOnUiThread { m.tab("join") }; shot2("$theme-04-join-miner")
        rule.runOnUiThread { m.chooseMode("wallet"); m.tab("join") }; shot2("$theme-05-join-wallet-only")
        rule.runOnUiThread { m.chooseMode("ngo"); m.tab("join") }; shot2("$theme-06-ngo")
        rule.runOnUiThread { m.go("guide") }; shot2("$theme-07-guide")
        rule.runOnUiThread { m.go("guide", mapOf("section" to "ngos")) }; shot2("$theme-08-guide-ngos")
        rule.runOnUiThread { m.reset("wallet"); m.go("guide", mapOf("section" to "mpsy")) }; shot2("$theme-09-guide-mpsy")
        rule.runOnUiThread { m.reset("wallet"); m.tab("settings") }; shot2("$theme-10-settings")
        rule.runOnUiThread { m.go("setup") }; shot2("$theme-11-setup")
        rule.runOnUiThread { m.go("agreementView") }; shot2("$theme-15-agreement")
        rule.runOnUiThread { m.go("monitor") }; shot2("$theme-12-monitor")
        rule.runOnUiThread { m.go("password") }; shot2("$theme-13-password")
        rule.runOnUiThread { m.locked = true }; shot2("$theme-14-lock")
    }

    @Test fun dark() { prefs("dark", true); screens("dark") }
    @Test fun day() { prefs("light", true); screens("light") }
    @Test @Config(qualifiers = "w360dp-h4200dp-xhdpi") fun tall() { prefs("dark", true); screens("tall") }
    @Test fun welcome() {
        prefs("dark", false)
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { rule.activity.model.reset("welcome") }
        shot2("dark-00-welcome")
        rule.runOnUiThread { rule.activity.model.theme = "light" }
        shot2("light-00-welcome")
    }
    @Test @Config(qualifiers = "w360dp-h2600dp-xhdpi") fun welcomeTall() {
        prefs("dark", false)
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { rule.activity.model.reset("welcome") }
        shot2("tall-00-welcome")
    }
}
