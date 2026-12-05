package com.chaiandtapri.counter

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.content.Intent
import android.view.KeyEvent
import android.content.Context
import android.content.ComponentName
import android.content.ServiceConnection
import android.content.ContentValues
import android.Manifest
import android.net.Uri
import android.app.AlertDialog
import android.app.Activity
import android.app.Instrumentation
import android.os.Environment
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Messenger
import android.os.Message
import android.provider.MediaStore
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.text.InputType
import android.widget.Spinner
import android.widget.TextView
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Runs against Android's real SQLite implementation when an emulator/device is available. */
@RunWith(AndroidJUnit4::class)
class SqliteCounterPersistenceTest {
    @Test fun androidApplicationRegistersTheBackgroundSessionLockHost() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val application = context.applicationContext
        assertTrue("Manifest should install the app lifecycle owner", application is TapriApplication)
        assertEquals(5 * 60 * 1000L, TapriApplication.SESSION_BACKGROUND_TIMEOUT_MS)
    }

    @Test fun returningAfterBackgroundTimeoutClearsSessionAndRoutesToLocalSignIn() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val app = context.applicationContext as TapriApplication
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.clear()
        app.backgroundLock = BackgroundSessionLockPolicy(0)
        val accessMonitor = instrumentation.addMonitor(LocalAccessActivity::class.java.name, null, false)
        var firstWelcome: WelcomeActivity? = null
        var access: LocalAccessActivity? = null
        try {
            LocalSessionState.establish("Synthetic Background Lock Owner")
            firstWelcome = instrumentation.startActivitySync(Intent(context, WelcomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as WelcomeActivity
            // Finish would only test Activity bookkeeping. HOME exercises a genuine app
            // background transition while keeping the authenticated session alive.
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_HOME)
            val backgroundDeadline = System.currentTimeMillis() + 5_000
            while (!app.backgroundLock.isBackgrounded && System.currentTimeMillis() < backgroundDeadline) Thread.sleep(20)
            assertTrue("Sending the app to background should mark the process backgrounded (resumed=${app.backgroundLock.resumedActivityCount})", app.backgroundLock.isBackgrounded)

            LocalSessionState.establish("Synthetic Background Lock Owner")
            // The lock policy is expected to immediately finish Welcome and place
            // LocalAccessActivity on top, so start asynchronously and observe that route.
            instrumentation.runOnMainSync {
                context.startActivity(Intent(context, WelcomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            access = instrumentation.waitForMonitorWithTimeout(accessMonitor, 10_000) as? LocalAccessActivity
            assertNotNull("An expired background session must route to local authentication", access)
            assertFalse("Expired local session must be cleared before authentication", LocalSessionState.authenticated)
            var enrollment: AccessibilityNodeInfo? = null
            for (attempt in 0 until 120) {
                enrollment = findActiveText(instrumentation, "Set up owner access")
                if (enrollment != null) break
                Thread.sleep(100)
            }
            assertNotNull("Access route should show first-run enrollment when synthetic store has no owner", enrollment)
        } finally {
            instrumentation.removeMonitor(accessMonitor)
            instrumentation.runOnMainSync {
                access?.finish(); firstWelcome?.finish(); LocalSessionState.clear()
                app.backgroundLock = BackgroundSessionLockPolicy(TapriApplication.SESSION_BACKGROUND_TIMEOUT_MS)
            }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    private fun findActiveText(instrumentation: Instrumentation, target: String): AccessibilityNodeInfo? {
        val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
        fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
            if (node.text?.toString()?.equals(target, true) == true) return node
            for (index in 0 until node.childCount) node.getChild(index)?.let { visit(it)?.let { found -> return found } }
            return null
        }
        return visit(root)
    }

    @Test fun remoteCatalogueSnapshotReconcilesAcceptedProductsAndPreservesPendingLocalEdits() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic catalogue cache owner")
        val shopId = "00000000-0000-4000-8000-000000000002"
        try {
            SqliteCounterPersistence(context).use { persistence ->
                assertTrue(persistence.saveProduct(TapriProduct("pending_item", "Local Draft", "Snacks", 900, priceConfirmed = true), "catalogue-pending-local"))
                val identity = SyncEnvelopeIdentity("00000000-0000-4000-8000-000000000001", shopId, "00000000-0000-4000-8000-000000000003")
                val responseBody = """{"shopId":"$shopId","shopName":"Synthetic Shop","serverRevision":5,"catalogueCount":2,"catalogue":[{"productId":"pending_item","name":"Remote Version","category":"Snacks","unitPricePaise":1000,"active":true,"favorite":false,"priceConfirmed":true,"aliases":[],"scanCode":null,"reorderThreshold":null,"unitLabel":"units","purchaseUnitLabel":"units","baseUnitsPerPurchaseUnit":1},{"productId":"remote_water","name":"Water","category":"Drinks","unitPricePaise":2000,"active":true,"favorite":false,"priceConfirmed":true,"aliases":["water"],"scanCode":null,"reorderThreshold":8,"unitLabel":"bottle","purchaseUnitLabel":"crate","baseUnitsPerPurchaseUnit":24}],"evidence":{"scope":"accepted","pricing":"paise","stock":"none","privacy":"cost omitted"}}"""
                val transport = object : SyncHttpTransport {
                    override fun post(endpoint: String, bearerToken: String, body: String) = error("POST is not used by catalogue pull.")
                    override fun get(endpoint: String, bearerToken: String) = SyncHttpResponse(200, responseBody)
                }
                val client = SyncCatalogueClient(transport)
                val snapshot = client.fetch("https://sync.example.test", identity, "synthetic-owner-token")
                assertEquals(24, snapshot.products.single { it.productId == "remote_water" }.baseUnitsPerPurchaseUnit)
                val costBearing = responseBody.replace("\"baseUnitsPerPurchaseUnit\":24", "\"baseUnitsPerPurchaseUnit\":24,\"estimatedUnitCostPaise\":200")
                val invalidClient = SyncCatalogueClient(object : SyncHttpTransport {
                    override fun post(endpoint: String, bearerToken: String, body: String) = error("POST is not used.")
                    override fun get(endpoint: String, bearerToken: String) = SyncHttpResponse(200, costBearing)
                })
                assertThrows(SyncProtocolException::class.java) { invalidClient.fetch("https://sync.example.test", identity, "synthetic-owner-token") }
                val wrongShop = responseBody.replace(shopId, "00000000-0000-4000-8000-000000000004")
                val wrongShopClient = SyncCatalogueClient(object : SyncHttpTransport {
                    override fun post(endpoint: String, bearerToken: String, body: String) = error("POST is not used.")
                    override fun get(endpoint: String, bearerToken: String) = SyncHttpResponse(200, wrongShop)
                })
                assertThrows(SyncProtocolException::class.java) { wrongShopClient.fetch("https://sync.example.test", identity, "synthetic-owner-token") }
                assertTrue(persistence.applyRemoteCatalogueSnapshot(snapshot))
                val products = persistence.loadProducts().associateBy { it.productId }
                assertEquals("Local Draft", products.getValue("pending_item").name)
                assertEquals("Water", products.getValue("remote_water").name)
                assertEquals(24, products.getValue("remote_water").baseUnitsPerPurchaseUnit)
                assertEquals(null, products.getValue("remote_water").estimatedUnitCostPaise)
                assertFalse(persistence.load()!!.stock.containsKey("remote_water"))
                val newer = snapshot.copy(serverRevision = 6, products = snapshot.products.map {
                    if (it.productId == "remote_water") it.copy(name = "Mineral Water", unitPricePaise = 2100) else it
                })
                assertTrue(persistence.applyRemoteCatalogueSnapshot(newer))
                assertEquals("Local Draft", persistence.loadProducts().single { it.productId == "pending_item" }.name)
                assertEquals("Mineral Water", persistence.loadProducts().single { it.productId == "remote_water" }.name)
                assertEquals(6L, persistence.loadSyncCursor())
                assertFalse(persistence.applyRemoteCatalogueSnapshot(snapshot.copy(serverRevision = 5)))
                assertFalse(persistence.applyRemoteCatalogueSnapshot(snapshot.copy(shopId = "00000000-0000-4000-8000-000000000004", serverRevision = 7)))
            }
        } finally {
            LocalSessionState.clear()
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun productCatalogueSaveCreatesSendableEncryptedOutboxWithPurchaseConversion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic catalogue sync owner")
        try {
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                assertTrue(model.saveProduct(TapriProduct("sync_water", "Sync Water", "Drinks", 2000, priceConfirmed = true,
                    aliases = listOf("water"), estimatedUnitCostPaise = 125, unitLabel = "bottle", purchaseUnitLabel = "crate", baseUnitsPerPurchaseUnit = 24)).startsWith("Product saved"))
            }
            val outbox = SqliteCounterPersistence(context).use { it.loadPendingSyncEvents(10) }
            assertEquals(1, outbox.size)
            assertEquals(1, outbox.single().payloadVersion)
            val product = JSONObject(outbox.single().payloadJson!!).getJSONArray("catalogue").getJSONObject(0)
            assertEquals("sync_water", product.getString("productId"))
            assertEquals("crate", product.getString("purchaseUnitLabel"))
            assertEquals(24, product.getInt("baseUnitsPerPurchaseUnit"))
            assertEquals("bottle", product.getString("unitLabel"))
            assertTrue(product.isNull("scanCode"))
        } finally {
            LocalSessionState.clear()
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    private fun scrollActiveWindowForward(root: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = null
        fun visit(node: AccessibilityNodeInfo) {
            if (target == null && node.isScrollable) target = node
            for (index in 0 until node.childCount) node.getChild(index)?.let(::visit)
        }
        visit(root)
        target?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    }

    @Before fun establishSyntheticOwnerSessionForScreenTests() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            LocalSessionState.establish("Synthetic test owner")
        }
    }

    @After fun clearSyntheticOwnerSession() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { LocalSessionState.clear() }
    }

    @Test fun localOwnerEnrollmentWrongSecretsLockoutAndUnlockArePersisted() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LocalSessionState.clear()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        assertTrue(!LocalOwnerAuth.hasOwner(context))
        assertTrue(LocalOwnerAuth.enroll(context, "  TapriOwner ", "Shop Owner", "correct horse battery staple".toCharArray()))
        assertTrue(LocalOwnerAuth.hasOwner(context))
        SqliteCounterPersistence(context).use { assertEquals(600_000, it.loadLocalOwnerCredential("tapriowner")?.iterations) }
        assertEquals(AuthResult.REJECTED, LocalOwnerAuth.authenticate(context, "tapriowner", "incorrect passphrase".toCharArray(), 1_000_000))
        repeat(3) { assertEquals(AuthResult.REJECTED, LocalOwnerAuth.authenticate(context, "tapriowner", "incorrect passphrase".toCharArray(), 1_000_001L + it)) }
        assertEquals(AuthResult.TEMPORARILY_LOCKED, LocalOwnerAuth.authenticate(context, "tapriowner", "incorrect passphrase".toCharArray(), 1_000_010))
        assertEquals(AuthResult.TEMPORARILY_LOCKED, LocalOwnerAuth.authenticate(context, "tapriowner", "correct horse battery staple".toCharArray(), 1_000_020))
        assertEquals(AuthResult.ACCEPTED, LocalOwnerAuth.authenticate(context, "tapriowner", "correct horse battery staple".toCharArray(), 1_061_000))
        assertEquals("Shop Owner", LocalSessionState.ownerDisplayName)
        SqliteCounterPersistence(context).use { db ->
            val events = db.loadAuditRecords()
            assertEquals("local-owner", events.single { it.event == "local_owner.enrolled" }.actorId)
            assertEquals("local-owner", events.single { it.event == "local_owner.login_succeeded" }.actorId)
            assertTrue(events.filter { it.event == "local_owner.login_failed" }.all { it.actorId == null })
        }
        LocalSessionState.clear()
        assertEquals(AuthResult.ACCEPTED, LocalOwnerAuth.authenticate(context, "tapriowner", "correct horse battery staple".toCharArray(), 1_062_000))
        LocalSessionState.clear()
    }

    @Test fun ownerAccessScreenAuthenticatesAndOpensProtectedCounter() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.clear()
        val secret = "Synthetic owner access passphrase".toCharArray()
        assertTrue(LocalOwnerAuth.enroll(context, "screenowner", "Screen Test Owner", secret))

        val mainMonitor = Instrumentation.ActivityMonitor(MainActivity::class.java.name, null, false)
        var access: LocalAccessActivity? = null
        var main: MainActivity? = null
        try {
            instrumentation.addMonitor(mainMonitor)
            access = instrumentation.startActivitySync(Intent(context, LocalAccessActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LocalAccessActivity
            fun awaitNode(hint: String? = null, text: String? = null, className: String? = null): AccessibilityNodeInfo {
                var tree = ""
                repeat(180) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    var found: AccessibilityNodeInfo? = null
                    val labels = mutableListOf<String>()
                    fun visit(node: AccessibilityNodeInfo) {
                        node.text?.toString()?.let(labels::add)
                        node.hintText?.toString()?.let(labels::add)
                        val matches = when {
                            hint != null -> node.hintText?.toString()?.equals(hint, true) == true
                            text != null -> node.text?.toString()?.equals(text, true) == true
                            else -> node.className?.toString() == className
                        }
                        if (found == null && matches) found = node
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::visit)
                    }
                    if (root != null) visit(root)
                    tree = labels.joinToString(" | ")
                    found?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Owner access UI node not found: hint=$hint text=$text class=$className; UI=$tree")
            }
            assertTrue(awaitNode(hint = "Owner username").performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "screenowner") }))
            assertTrue(awaitNode(hint = "Passphrase").performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Synthetic owner access passphrase") }))
            assertTrue(awaitNode(text = "Unlock shop").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            main = mainMonitor.waitForActivityWithTimeout(120_000) as? MainActivity
            assertNotNull("Valid local owner sign-in should open the protected counter", main)
            assertTrue(awaitNode(text = "Owner: Screen Test Owner").text.toString().contains("Screen Test Owner"))
            assertTrue(LocalSessionState.authenticated)
        } finally {
            instrumentation.removeMonitor(mainMonitor)
            instrumentation.runOnMainSync { main?.finish(); access?.finish(); LocalSessionState.clear() }
            Thread.sleep(300)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun unreadableEncryptedStoreOffersRecoveryWithoutOwnerEnrollmentOrDataReplacement() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.clear()
        val database = context.getDatabasePath(SqliteCounterPersistence.DATABASE_NAME)
        database.parentFile?.mkdirs()
        val preservedBytes = "synthetic-corrupt-encrypted-store-preserve-me".toByteArray(Charsets.US_ASCII)
        database.writeBytes(preservedBytes)
        val originalBytes = database.readBytes()
        val recoveryMonitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
        var access: LocalAccessActivity? = null
        var recovery: MainActivity? = null
        try {
            access = instrumentation.startActivitySync(Intent(context, LocalAccessActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LocalAccessActivity
            fun find(text: String? = null, hint: String? = null): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
                fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    if ((text != null && node.text?.toString()?.equals(text, true) == true) ||
                        (hint != null && node.hintText?.toString()?.equals(hint, true) == true)) return node
                    for (index in 0 until node.childCount) node.getChild(index)?.let { visit(it)?.let { found -> return found } }
                    return null
                }
                return visit(root)
            }
            fun await(text: String? = null, hint: String? = null): AccessibilityNodeInfo {
                repeat(120) { find(text, hint)?.let { return it }; Thread.sleep(100) }
                throw AssertionError("Recovery-only access control not found: text=$text hint=$hint")
            }
            await(text = "Shop storage needs recovery")
            assertNotNull("Recovery entry should be offered", find(text = "Backup & Recovery"))
            assertNotNull("Retry should recheck the existing store", find(text = "Retry local storage"))
            assertNull("Corrupt data must not be mistaken for first-run owner enrollment", find(text = "Create owner account"))
            assertNull("Corrupt data must not be mistaken for an existing owner login", find(hint = "Owner username"))
            assertTrue("No new owner session may be established", !LocalSessionState.authenticated)
            assertTrue("The corrupt store must remain byte-for-byte preserved before recovery", database.readBytes().contentEquals(originalBytes))

            assertTrue(await(text = "Backup & Recovery").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            recovery = recoveryMonitor.waitForActivityWithTimeout(30_000) as? MainActivity
            assertNotNull("Recovery should open without opening the unreadable shop database", recovery)
            await(text = "Restore from backup")
            assertNull("Recovery-only access cannot export the unreadable local store", find(text = "Create encrypted backup"))
            assertTrue("Restore entry must preserve the corrupt source before a verified replacement", database.readBytes().contentEquals(originalBytes))
        } finally {
            instrumentation.removeMonitor(recoveryMonitor)
            instrumentation.runOnMainSync { recovery?.finish(); access?.finish(); LocalSessionState.clear() }
            Thread.sleep(250)
            assertTrue("The startup path must not alter the damaged source file", database.readBytes().contentEquals(originalBytes))
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun firstOwnerEnrollmentRoutesToShopSetup() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.clear()
        val access = instrumentation.startActivitySync(Intent(context, LocalAccessActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val setupMonitor = instrumentation.addMonitor(ShopSetupActivity::class.java.name, null, false)
        var setup: ShopSetupActivity? = null
        try {
            fun find(hint: String? = null, text: String? = null): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
                fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    if ((hint != null && node.hintText?.toString() == hint) ||
                        (text != null && node.text?.toString()?.equals(text, true) == true)) return node
                    for (index in 0 until node.childCount) node.getChild(index)?.let { visit(it)?.let { found -> return found } }
                    return null
                }
                return visit(root)
            }
            fun await(hint: String? = null, text: String? = null): AccessibilityNodeInfo {
                repeat(120) { find(hint, text)?.let { return it }; Thread.sleep(100) }
                throw AssertionError("Owner enrollment control not found: hint=$hint text=$text")
            }
            fun set(hint: String, value: String) {
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
                assertTrue("Could not enter $hint", await(hint = hint).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            }
            await(text = "Set up owner access")
            set("Owner username", "firstshopowner")
            set("Owner display name", "First Shop Owner")
            set("Passphrase (12+ characters)", "Synthetic onboarding owner secret")
            assertTrue(await(text = "Create owner account").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            setup = setupMonitor.waitForActivityWithTimeout(90_000) as? ShopSetupActivity
            assertNotNull("First owner enrollment should continue into CT-02 Shop Setup", setup)
            assertTrue(LocalSessionState.isOwner)
            assertTrue("New owner access should persist", LocalOwnerAuth.hasOwner(context))
        } finally {
            instrumentation.removeMonitor(setupMonitor)
            instrumentation.runOnMainSync { setup?.finish(); access.finish(); LocalSessionState.clear() }
            Thread.sleep(300)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun shopHomeShowsMissingFirstSaleSetupAndRoutesToStockCount() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic setup owner")
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveShopProfile(ShopProfile(shopName = "Synthetic Setup Tapri")).startsWith("Shop setup saved"))
            assertTrue(model.saveProduct(TapriProduct("setup_tea", "Setup Tea", "Chai", 1200, true, true, true)).startsWith("Product saved"))
        }
        val home = instrumentation.startActivitySync(Intent(context, ShopHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val stockMonitor = instrumentation.addMonitor(StockCountActivity::class.java.name, null, false)
        var stockCount: StockCountActivity? = null
        try {
            fun find(text: String): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
                fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    if (node.text?.toString()?.contains(text, true) == true) return node
                    for (index in 0 until node.childCount) node.getChild(index)?.let { visit(it)?.let { found -> return found } }
                    return null
                }
                return visit(root)
            }
            fun await(text: String): AccessibilityNodeInfo {
                repeat(100) { find(text)?.let { return it }; Thread.sleep(100) }
                throw AssertionError("Shop Home setup action not found: $text")
            }
            fun findExactText(text: String): AccessibilityNodeInfo? {
                fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    if (node.text?.toString() == text) return node
                    for (index in 0 until node.childCount) node.getChild(index)?.let { visit(it)?.let { found -> return found } }
                    return null
                }
                return instrumentation.uiAutomation.rootInActiveWindow?.let(::visit)
            }
            await("First-sale setup")
            assertNotNull(find("Today's recorded activity"))
            assertNotNull(find("Sales from orders created today"))
            assertNotNull(find("Cash collections recorded today"))
            assertNotNull(find("Current UPI due on today's orders"))
            assertNotNull(find("Profit, verified UPI, bank settlement"))
            assertNotNull(find("Shop identity"))
            assertNotNull(find("Sellable products"))
            assertNotNull(find("Physical opening stock"))
            val before = SqliteCounterPersistence(context).use { it.load() }
            assertNotNull("The shop should show one next-step setup action", find("Continue setup"))
            assertNull("The obsolete duplicate stock action must be absent", findExactText("Confirm physical opening stock"))
            assertTrue(await("Continue setup").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            stockCount = stockMonitor.waitForActivityWithTimeout(15_000) as? StockCountActivity
            assertNotNull("The setup checklist should open the actual CT-16 stock count", stockCount)
            val after = SqliteCounterPersistence(context).use { it.load() }
            assertEquals("Opening the setup action must not mutate the ledger", before, after)
        } finally {
            instrumentation.removeMonitor(stockMonitor)
            instrumentation.runOnMainSync { stockCount?.finish(); home.finish() }
            Thread.sleep(300)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun localStaffPinAuthenticationRoleAndDisablePersist() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic owner")
        assertTrue(LocalOwnerAuth.enroll(context, "stafftestowner", "Synthetic owner", "staff fixture owner passphrase".toCharArray()))
        LocalSessionState.establish("Synthetic owner")
        assertTrue(LocalStaffAuth.create(context, "cashier01", "Counter Cashier", StaffRole.CASHIER, "123456".toCharArray()))
        assertEquals(AuthResult.REJECTED, LocalStaffAuth.authenticate(context, "cashier01", "000000".toCharArray(), 2_000_000))
        assertEquals(AuthResult.ACCEPTED, LocalStaffAuth.authenticate(context, "cashier01", "123456".toCharArray(), 2_000_001))
        assertEquals(StaffRole.CASHIER, LocalSessionState.role)
        assertTrue(LocalSessionState.authenticated)
        assertFalse(LocalSessionState.isOwner)
        assertFalse(LocalSessionState.isManager)
        LocalSessionState.establish("Synthetic owner")
        assertTrue(LocalStaffAuth.create(context, "manager01", "Counter Manager", StaffRole.MANAGER, "654321".toCharArray()))
        LocalSessionState.clear()
        assertEquals(AuthResult.ACCEPTED, LocalStaffAuth.authenticate(context, "manager01", "654321".toCharArray(), 2_000_002))
        assertTrue(LocalSessionState.isManager)
        assertFalse(LocalSessionState.isOwner)
        SqliteCounterPersistence(context).use { db ->
            assertEquals(StaffRole.CASHIER, db.loadStaffCredential("cashier01")?.account?.role)
            assertTrue("A manager cannot disable staff accounts", runCatching {
                db.setStaffAccountEnabled("cashier01", false, java.util.UUID.randomUUID().toString())
            }.exceptionOrNull() is SecurityException)
            LocalSessionState.establish("Synthetic owner")
            assertTrue(db.setStaffAccountEnabled("cashier01", false, java.util.UUID.randomUUID().toString()))
            val audit = db.loadAuditRecords()
            assertEquals("local-owner", audit.filter { it.event.startsWith("staff.account_created") }.first { it.event.contains("CASHIER") }.actorId)
            assertEquals("local-owner", audit.filter { it.event.startsWith("staff.account_created") }.first { it.event.contains("MANAGER") }.actorId)
            assertEquals("cashier01", audit.single { it.event == "staff.login_succeeded" && it.actorId == "cashier01" }.actorId)
            assertTrue(audit.filter { it.event == "staff.login_failed" }.all { it.actorId == null })
            assertEquals("local-owner", audit.single { it.event == "staff.account_disabled" }.actorId)
        }
        LocalSessionState.clear()
        assertEquals(AuthResult.REJECTED, LocalStaffAuth.authenticate(context, "cashier01", "123456".toCharArray(), 2_000_100))
        LocalSessionState.clear()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun businessAuditRecordsPersistAuthenticatedActorAcrossEncryptedReopen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic owner")
        CounterModel(SqliteCounterPersistence(context)).use { model ->
            assertTrue(model.saveProduct(TapriProduct("audit_tea", "Audit Tea", "Tea", 1250, priceConfirmed = true)).contains("Product saved"))
            assertTrue(model.saveShopProfile(ShopProfile("Audit Shop", "tea_snacks", "hi-IN", "INR")).startsWith("Shop setup saved"))
            assertTrue(model.saveCustomerProfile(CustomerProfile("audit-customer", "Audit Customer")).contains("Customer profile saved"))
            assertTrue(model.apply("actor-correction-draft", ProposedCommand("create", null, "create draft", "chai", 2)).contains("Order #12 created"))
            LocalSessionState.establishStaff("audit-cashier", "Synthetic Cashier", StaffRole.CASHIER)
            assertTrue(model.saveProduct(TapriProduct("blocked_tea", "Blocked Tea", "Tea", 900, priceConfirmed = true)).contains("SecurityException"))
            assertTrue(model.saveShopProfile(ShopProfile("Unauthorized Edit", "tea_snacks", "hi-IN", "INR")).contains("SecurityException"))
            assertTrue(model.saveCustomerProfile(CustomerProfile("blocked-customer", "Private Customer", "+919900001111", true)).contains("SecurityException"))
            assertTrue(model.updateCustomerProfile(CustomerProfile("audit-customer", "Changed Customer" )).contains("SecurityException"))
            assertTrue(model.apply("cashier-order-line-correction", ProposedCommand("remove", 12, "cashier correction", "chai", 1, auditReason = "Correction requested")).contains("SecurityException"))
            assertTrue(model.cancelOrder(12, "cashier attempted cancellation", "cashier-order-cancel").contains("SecurityException"))
            assertTrue(model.recordExpense("rent", 500, "cash", "cashier attempted expense", "cashier-expense").contains("SecurityException"))
            assertEquals(2, model.allOrders().single { it.number == 12 }.lines.single().quantity)
            assertEquals(Fulfillment.TAKEN, model.allOrders().single { it.number == 12 }.fulfillment)
            assertTrue(model.expenseHistory().isEmpty())
            assertTrue(model.confirmOpeningStock("chai", 4, "synthetic attribution test", "actor-attributed-opening").contains("4 units"))
            assertTrue(model.quickSale(listOf("chai" to 1), "cash", commandId = "actor-attributed-sale").startsWith("Quick sale"))
            val cashierRefund = model.refundOrder(13, "cashier attempted refund", "not_restocked", true, "cashier-refund")
            assertTrue(cashierRefund.contains("SecurityException"))
            assertFalse(model.allOrders().single { it.number == 13 }.voided)
            LocalSessionState.establishStaff("audit-manager", "Synthetic Manager", StaffRole.MANAGER)
            assertTrue(model.saveCustomerProfile(CustomerProfile("manager-customer", "Manager Customer")).contains("Customer profile saved"))
            assertTrue(model.apply("manager-order-line-correction", ProposedCommand("remove", 12, "manager correction", "chai", 1, expectedRevision = model.allOrders().single { it.number == 12 }.revision, auditReason = "Duplicate item entered")).contains("Item removed"))
            LocalSessionState.establish("Synthetic owner")
            val record = model.auditRecords().single { it.commandId == "actor-attributed-sale" }
            assertEquals("audit-cashier", record.actorId)
            assertFalse(record.event.contains("123456"))
            assertEquals("local-owner", model.auditRecords().single { it.event.contains("product.catalog_saved product_id=audit_tea") }.actorId)
            assertEquals("local-owner", model.auditRecords().single { it.event.contains("shop.profile_updated") }.actorId)
            assertTrue(model.auditRecords().none { it.event.contains("product.catalog_saved product_id=blocked_tea") })
            assertTrue(model.auditRecords().none { it.event.contains("customer.profile_saved") && it.actorId == "audit-cashier" })
            assertEquals("audit-manager", model.auditRecords().single { it.event.contains("customer.profile_saved") && it.actorId == "audit-manager" }.actorId)
            assertEquals("audit-manager", model.auditRecords().single { it.event.contains("remove #12") }.actorId)
            assertEquals("audit-cashier", model.auditRecords().single { it.commandId == "actor-attributed-opening" }.actorId)
        }
        LocalSessionState.clear()
        CounterModel(SqliteCounterPersistence(context)).use { reopened ->
            val record = reopened.auditRecords().single { it.commandId == "actor-attributed-sale" }
            assertEquals("audit-cashier", record.actorId)
            assertTrue(record.event.contains("quick_sale"))
        }
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun schemaV24ToV25AddsActorColumnAndPreservesHistoricalAudit() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val prior = SqliteCounterPersistence(context)
        prior.writableDatabase.execSQL("INSERT INTO audit_events(event_id,command_id,event,created_at) VALUES('legacy-audit','legacy-command','legacy.event',123)")
        prior.writableDatabase.execSQL("ALTER TABLE audit_events DROP COLUMN actor_id")
        prior.writableDatabase.version = 24
        prior.close()

        SqliteCounterPersistence(context).use { upgraded ->
            assertEquals(34, upgraded.readableDatabase.version)
            val record = upgraded.loadAuditRecords().single { it.eventId == "legacy-audit" }
            assertEquals("legacy.event", record.event)
            assertNull(record.actorId)
        }
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun cashierCanSignInThroughAccessScreenAndSeesCounterOnlyMenu() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.clear()
        assertTrue(LocalOwnerAuth.enroll(context, "ui-owner", "UI Test Owner", "Synthetic owner passphrase for staff UI".toCharArray()))
        LocalSessionState.establish("UI Test Owner")
        assertTrue(LocalStaffAuth.create(context, "ui-cashier", "UI Test Cashier", StaffRole.CASHIER, "246810".toCharArray()))
        LocalSessionState.clear()

        val mainMonitor = Instrumentation.ActivityMonitor(MainActivity::class.java.name, null, false)
        var access: LocalAccessActivity? = null
        var main: MainActivity? = null
        try {
            instrumentation.addMonitor(mainMonitor)
            access = instrumentation.startActivitySync(Intent(context, LocalAccessActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LocalAccessActivity
            fun find(text: String? = null, hint: String? = null): AccessibilityNodeInfo {
                var last = ""
                repeat(160) {
                    var selected: AccessibilityNodeInfo? = null
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    val labels = mutableListOf<String>()
                    fun walk(node: AccessibilityNodeInfo) {
                        node.text?.toString()?.let(labels::add)
                        node.hintText?.toString()?.let(labels::add)
                        if (selected == null && ((text != null && node.text?.toString()?.startsWith(text, true) == true) || (hint != null && node.hintText?.toString() == hint))) selected = node
                        for (i in 0 until node.childCount) node.getChild(i)?.let(::walk)
                    }
                    root?.let(::walk)
                    last = labels.joinToString(" | ")
                    selected?.let { return it }
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Staff access UI element not found: text=$text hint=$hint; screen=$last")
            }
            assertTrue(find(text = "Staff sign in").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(find(hint = "Staff ID").performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "ui-cashier") }))
            assertTrue(find(hint = "Six-digit PIN").performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "246810") }))
            assertTrue(find(text = "Sign in").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            main = mainMonitor.waitForActivityWithTimeout(120_000) as? MainActivity
            assertNotNull("Cashier PIN should open the counter", main)
            assertEquals("ui-cashier", LocalSessionState.actorId)
            assertEquals(StaffRole.CASHIER, LocalSessionState.role)
            assertTrue(find(text = "Cashier: UI Test Cashier").text.toString().contains("Cashier"))
            assertTrue(find(text = "Quick Sale").text.toString().contains("Quick Sale", ignoreCase = true))
            var staffAdminVisible = false
            runCatching { find(text = "Staff Accounts"); staffAdminVisible = true }
            assertFalse("Cashier must not see owner staff administration", staffAdminVisible)
        } finally {
            instrumentation.removeMonitor(mainMonitor)
            instrumentation.runOnMainSync { main?.finish(); access?.finish(); LocalSessionState.clear() }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun ownerCanCreateAndDisableStaffFromManagementScreen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.clear()
        assertTrue(LocalOwnerAuth.enroll(context, "staff-admin-owner", "Staff Admin Owner", "Synthetic owner passphrase for staff admin".toCharArray()))
        LocalSessionState.establish("Staff Admin Owner")
        val activity = instrumentation.startActivitySync(Intent(context, StaffManagementActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as StaffManagementActivity
        try {
            fun find(text: String? = null, hint: String? = null): AccessibilityNodeInfo {
                var screen = ""
                repeat(120) {
                    var match: AccessibilityNodeInfo? = null
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    val labels = mutableListOf<String>()
                    fun walk(node: AccessibilityNodeInfo) {
                        node.text?.toString()?.let(labels::add)
                        node.hintText?.toString()?.let(labels::add)
                        if (match == null && ((text != null && node.text?.toString()?.startsWith(text, true) == true) || (hint != null && node.hintText?.toString() == hint))) match = node
                        for (i in 0 until node.childCount) node.getChild(i)?.let(::walk)
                    }
                    root?.let(::walk)
                    screen = labels.joinToString(" | ")
                    match?.let { return it }
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Staff management UI node not found: text=$text hint=$hint; UI=$screen")
            }
            fun enter(hint: String, value: String) {
                assertTrue(find(hint = hint).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }))
            }

            val staffId = "managed-ui"
            enter("Staff ID", staffId)
            enter("Display name", "Managed Cashier")
            enter("Six-digit PIN", "135790")
            instrumentation.runOnMainSync {
                fun findSpinner(view: View): Spinner? {
                    if (view is Spinner) return view
                    if (view is ViewGroup) for (i in 0 until view.childCount) findSpinner(view.getChildAt(i))?.let { return it }
                    return null
                }
                (findSpinner(activity.findViewById(android.R.id.content)) ?: throw AssertionError("Role selector missing")).setSelection(0)
            }
            assertTrue(find(text = "Create staff account").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue("Account creation should show success feedback", find(text = "Staff account created.").text.toString().contains("created", true))
            SqliteCounterPersistence(context).use { db ->
                val credential = db.loadStaffCredential(staffId)
                assertNotNull(credential)
                assertEquals("Managed Cashier", credential?.account?.displayName)
                assertEquals(StaffRole.CASHIER, credential?.account?.role)
                assertTrue(credential?.account?.enabled == true)
                assertFalse(credential?.verifier?.toString(Charsets.UTF_8)?.contains("135790") == true)
            }
            assertTrue(find(text = "Disable Managed Cashier").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(find(text = "Account status updated.").text.toString().contains("updated", true))
            SqliteCounterPersistence(context).use { db -> assertFalse(db.loadStaffCredential(staffId)?.account?.enabled ?: true) }
        } finally {
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.clear() }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun devicePermissionsScreenDisclosesOptionalAccessAndTypedFallback() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.getSharedPreferences("ct04_permission_history", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        runCatching { instrumentation.uiAutomation.revokeRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO) }
        runCatching { instrumentation.uiAutomation.revokeRuntimePermission(context.packageName, Manifest.permission.CAMERA) }
        if (android.os.Build.VERSION.SDK_INT >= 31) runCatching { instrumentation.uiAutomation.revokeRuntimePermission(context.packageName, Manifest.permission.BLUETOOTH_CONNECT) }
        val activity = instrumentation.startActivitySync(Intent(context, DevicePermissionsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val strings = mutableListOf<String>()
        fun collect(view: View) {
            if (view is TextView) strings += view.text.toString()
            if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
        }
        instrumentation.runOnMainSync { collect(activity.findViewById(android.R.id.content)) }
        assertTrue(strings.any { it.contains("Device Permissions") })
        assertTrue(strings.any { it.contains("Microphone") && it.contains("typed fallback") })
        assertTrue(strings.any { it.contains("Not granted") || it.contains("Denied") })
        assertTrue(strings.any { it.contains("Bluetooth route access") })
        assertTrue(strings.any { it.contains("Camera · Not granted") && it.contains("typed fallback") })
        assertTrue(strings.any { it.contains("Request camera permission for product scanning") })
        assertTrue(strings.any { it.contains("No broad storage permission") })
        assertTrue(strings.any { it.contains("Request optional voice permissions") })
        instrumentation.runOnMainSync { activity.finish() }
    }

    @Test fun devicePermissionsScreenRefreshesAfterRuntimePermissionGrant() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val audio = Manifest.permission.RECORD_AUDIO
        val bluetooth = Manifest.permission.BLUETOOTH_CONNECT
        runCatching { instrumentation.uiAutomation.revokeRuntimePermission(context.packageName, audio) }
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            runCatching { instrumentation.uiAutomation.revokeRuntimePermission(context.packageName, bluetooth) }
        }
        context.getSharedPreferences("ct04_permission_history", Context.MODE_PRIVATE).edit().clear().commit()
        val activity = instrumentation.startActivitySync(Intent(context, DevicePermissionsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val request = mutableListOf<Button>()
        fun collectButtons(view: View) {
            if (view is Button && view.text.toString().contains("Request optional voice permissions")) request += view
            if (view is ViewGroup) for (index in 0 until view.childCount) collectButtons(view.getChildAt(index))
        }
        instrumentation.runOnMainSync { collectButtons(activity.findViewById(android.R.id.content)) }
        assertEquals("Permission request control should be present", 1, request.size)
        instrumentation.runOnMainSync { request.single().performClick() }

        fun findAndClickGrant(root: AccessibilityNodeInfo?): Boolean {
            if (root == null) return false
            val label = root.text?.toString()?.trim().orEmpty()
            val isGrant = label == "While using the app" || label == "Allow" || label == "Allow while using the app"
            if (isGrant && root.isEnabled && root.isClickable) return root.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            for (index in 0 until root.childCount) if (findAndClickGrant(root.getChild(index))) return true
            return false
        }

        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            val audioGranted = context.checkSelfPermission(audio) == android.content.pm.PackageManager.PERMISSION_GRANTED
            val bluetoothGranted = android.os.Build.VERSION.SDK_INT < 31 ||
                context.checkSelfPermission(bluetooth) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (audioGranted && bluetoothGranted) break
            val root = instrumentation.uiAutomation.rootInActiveWindow
            findAndClickGrant(root)
            root?.recycle()
            Thread.sleep(250)
        }
        assertEquals(android.content.pm.PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(audio))
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            assertEquals(android.content.pm.PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(bluetooth))
        }
        Thread.sleep(1_000)
        val strings = mutableListOf<String>()
        fun collectText(view: View) {
            if (view is TextView) strings += view.text.toString()
            if (view is ViewGroup) for (index in 0 until view.childCount) collectText(view.getChildAt(index))
        }
        instrumentation.runOnMainSync { collectText(activity.findViewById(android.R.id.content)) }
        assertTrue(strings.any { it.contains("Microphone · Granted") })
        if (android.os.Build.VERSION.SDK_INT >= 31) assertTrue(strings.any { it.contains("Bluetooth route access · Granted") })
        instrumentation.runOnMainSync { activity.finish() }
    }

    @Test fun devicePermissionsScreenRequestsOptionalNotificationAccess() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val permission = Manifest.permission.POST_NOTIFICATIONS
        val permissionWasGranted = context.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED
        context.getSharedPreferences("ct04_permission_history", Context.MODE_PRIVATE).edit().remove("requested:$permission").commit()
        val activity = instrumentation.startActivitySync(Intent(context, DevicePermissionsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val strings = mutableListOf<String>()
        val requestButtons = mutableListOf<Button>()
        fun collect(view: View) {
            if (view is TextView) strings += view.text.toString()
            if (view is Button && view.text.toString() == "Grant Android notification permission") requestButtons += view
            if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
        }
        instrumentation.runOnMainSync { collect(activity.findViewById(android.R.id.content)) }
        assertTrue(strings.any { it.contains("Notifications") })
        assertTrue(strings.any { it.contains("must enable periodic reminders there yourself") })
        assertEquals(1, requestButtons.size)
        instrumentation.runOnMainSync { requestButtons.single().performClick() }

        fun clickAllow(node: AccessibilityNodeInfo?): Boolean {
            if (node == null) return false
            try {
                val text = node.text?.toString()?.trim().orEmpty()
                if ((text == "Allow" || text == "Allow notifications") && node.isEnabled && node.isClickable)
                    return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                for (index in 0 until node.childCount) {
                    val child = node.getChild(index)
                    val clicked = try { clickAllow(child) } finally { child?.recycle() }
                    if (clicked) return true
                }
                return false
            } finally {
                node.recycle()
            }
        }

        if (!permissionWasGranted) {
            val deadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < deadline &&
                context.checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                clickAllow(instrumentation.uiAutomation.rootInActiveWindow)
                Thread.sleep(250)
            }
        }
        assertEquals(android.content.pm.PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(permission))
        Thread.sleep(500)
        val refreshed = mutableListOf<String>()
        instrumentation.runOnMainSync {
            fun collectText(view: View) {
                if (view is TextView) refreshed += view.text.toString()
                if (view is ViewGroup) for (index in 0 until view.childCount) collectText(view.getChildAt(index))
            }
            collectText(activity.findViewById(android.R.id.content))
        }
        assertTrue(refreshed.any { it.contains("Notifications · Granted") })
        assertTrue(refreshed.any { it.contains("remain available") })
        instrumentation.runOnMainSync { activity.finish() }
    }

    @Test fun cloudSyncScreenIsOwnerGatedAndExplainsHttpsOutboxLimits() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        SyncSessionVault.resetForTests(context)
        context.getSharedPreferences("chai_tapri_sync_device_identity_v1", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        val activity = instrumentation.startActivitySync(Intent(context, CloudSyncActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val strings = mutableListOf<String>()
        val inputs = mutableListOf<EditText>()
        fun collect(view: View) {
            if (view is TextView) strings += view.text.toString() + " " + view.hint.toString()
            if (view is EditText) inputs += view
            if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
        }
        instrumentation.runOnMainSync { collect(activity.findViewById(android.R.id.content)) }
        assertTrue(strings.any { it.contains("Cloud Sync") })
        assertTrue(strings.any { it.contains("trusted HTTPS backend") })
        assertTrue(strings.any { it.contains("Create server account and save session") })
        assertTrue(strings.any { it.contains("Sign back into this registered shop and device") })
        assertTrue(strings.any { it.contains("Sync now") })
        assertTrue(strings.any { it.contains("Revoke server session") })
        val password = inputs.firstOrNull { it.hint?.toString() == "Account password" }
        assertNotNull(password)
        assertTrue(password!!.inputType and InputType.TYPE_TEXT_VARIATION_PASSWORD != 0)
        assertFalse(SyncSessionVault.encryptedEnvelopeForTests(context).values.any { it != null })
        instrumentation.runOnMainSync { activity.finish() }
    }

    @Test fun refundCorrectionScreenShowsAuditedItemAndAmountPathsForEligibleOrder() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("chai", "Test Chai", "Tea", 1500, priceConfirmed = true)).contains("saved"))
        assertTrue(model.confirmOpeningStock("chai", 10, "CT-12 screen fixture", "ct12-screen-stock").contains("10 units"))
        assertTrue(model.quickSale(listOf("chai" to 2), "cash", commandId = "ct12-screen-sale").startsWith("Quick sale"))
        val orderNumber = model.allOrders().single().number
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, RefundCorrectionActivity::class.java)
            .putExtra(RefundCorrectionActivity.EXTRA_ORDER_NUMBER, orderNumber)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val strings = mutableListOf<String>()
        fun collect(view: View) {
            if (view is TextView) strings += view.text.toString()
            if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
        }
        for (attempt in 0 until 80) {
            strings.clear()
            instrumentation.runOnMainSync { collect(activity.findViewById(android.R.id.content)) }
            if (strings.any { it.contains("Return delivered item(s)") }) break
            Thread.sleep(100)
        }
        assertTrue(strings.any { it.contains("Order #$orderNumber") })
        assertTrue(strings.any { it.contains("Return delivered item(s)") })
        assertTrue(strings.any { it.contains("Goodwill / amount correction") })
        assertTrue(strings.any { it.contains("staff-declared") })
        instrumentation.runOnMainSync { activity.finish() }
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun refundCorrectionScreenRequiresReasonAndConfirmsOpenOrderCancellation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val seed = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(seed.saveProduct(TapriProduct("ct12_cancel_tea", "CT12 Cancellation Tea", "Chai", 1000, priceConfirmed = true)).contains("Product saved"))
        assertTrue(seed.apply("ct12-cancel-create", ProposedCommand("create", null, "one cancellation tea", "ct12_cancel_tea", 1)).contains("Order #"))
        val orderNumber = seed.allOrders().single().number
        seed.close()
        LocalSessionState.establishStaff("ct12-manager", "Synthetic CT-12 Manager", StaffRole.MANAGER)

        val activity = instrumentation.startActivitySync(Intent(context, RefundCorrectionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(RefundCorrectionActivity.EXTRA_ORDER_NUMBER, orderNumber))
        try {
            val ui = instrumentation.uiAutomation
            fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
                fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if (node == null) return null
                    if (predicate(node)) return node
                    for (index in 0 until node.childCount) visit(node.getChild(index))?.let { return it }
                    return null
                }
                return visit(ui.rootInActiveWindow)
            }
            fun awaitNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
                repeat(100) {
                    findNode(predicate)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Expected CT-12 cancellation control did not appear")
            }
            fun click(text: String) {
                repeat(100) {
                    val node = findNode { it.text?.toString()?.equals(text, ignoreCase = true) == true }
                    var target = node
                    while (target != null) {
                        if (target.isClickable && target.isEnabled && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                        target = target.parent
                    }
                    Thread.sleep(100)
                }
                throw AssertionError("Could not click CT-12 control: $text")
            }

            awaitNode { it.text?.toString()?.contains("Order #$orderNumber") == true }
            click("Cancel open order #$orderNumber")
            awaitNode { it.hintText?.toString()?.contains("Required reason") == true }
            click("Review cancellation")
            val reason = awaitNode { it.hintText?.toString()?.contains("Required reason") == true }
            val reasonArgs = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Customer cancelled before preparation") }
            assertTrue("Cancellation reason must be entered before review", reason.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, reasonArgs))
            instrumentation.runOnMainSync {
                val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
            }
            instrumentation.waitForIdleSync()
            click("Review cancellation")
            awaitNode { it.text?.toString()?.contains("Customer cancelled before preparation") == true }
            click("Record cancellation")
            awaitNode { it.text?.toString()?.contains("CANCELLED") == true }

            SqliteCounterPersistence(context).use { db ->
                val snapshot = db.load() ?: error("Cancelled order snapshot missing")
                val cancelled = snapshot.orders.single { it.number == orderNumber }
                assertEquals(Fulfillment.CANCELLED, cancelled.fulfillment)
                assertEquals("Customer cancelled before preparation", cancelled.cancelReason)
                assertEquals(0, cancelled.lines.sumOf { it.deliveredQuantity * it.unitPricePaise })
                assertTrue("Cancellation before handover must not create tender/refund events", snapshot.paymentEntries.none { it.orderNumber == orderNumber })
                assertTrue("No stock was committed for an unfulfilled order", snapshot.stockMovements.none { it.orderNumber == orderNumber })
                val audit = db.loadAuditRecords()
                assertTrue("Cancellation audit entry should retain reason and authenticated manager actor: ${audit.joinToString { "${it.actorId}:${it.commandId}:${it.event}" }}",
                    audit.any { it.event.contains("order.cancelled") && it.event.contains("reason=Customer cancelled before preparation") && it.actorId == "ct12-manager" })
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun cashierIsRedirectedFromManagerGatedRefundCorrectionScreen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LocalSessionState.establishStaff("ct12-cashier", "Synthetic CT-12 Cashier", StaffRole.CASHIER)
        val accessMonitor = instrumentation.addMonitor(LocalAccessActivity::class.java.name, null, false)
        var refundActivity: Activity? = null
        try {
            refundActivity = instrumentation.startActivitySync(Intent(context, RefundCorrectionActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val access = instrumentation.waitForMonitorWithTimeout(accessMonitor, 5_000)
            assertNotNull("A cashier must be routed to the access screen", access)
            instrumentation.waitForIdleSync()
            assertTrue("The protected CT-12 activity should finish for a cashier", refundActivity!!.isFinishing)
            assertFalse("The session remains cashier-scoped", LocalSessionState.isManager)
        } finally {
            instrumentation.removeMonitor(accessMonitor)
            instrumentation.runOnMainSync { refundActivity?.finish(); LocalSessionState.clear() }
            Thread.sleep(250)
        }
    }

    @Test fun salesHistoryRefundsSplitTenderReceivableBeforeCashWithoutRestocking() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val seed = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(seed.saveProduct(TapriProduct("history_refund_tea", "History Refund Tea", "Chai", 1200, priceConfirmed = true)).contains("Product saved"))
        assertTrue(seed.saveCustomerProfile(CustomerProfile("history-refund-customer", "Synthetic Split Refund Customer")).contains("saved"))
        assertTrue(seed.confirmOpeningStock("history_refund_tea", 10, "synthetic CT-11/12 refund count", "history-refund-stock").contains("10 units"))
        assertTrue(seed.quickSaleSplit(listOf("history_refund_tea" to 2), 500, "history-refund-customer", "history-refund-sale").startsWith("Quick sale"))
        val orderNumber = seed.allOrders().single().number
        seed.close()

        val monitor = instrumentation.addMonitor(RefundCorrectionActivity::class.java.name, null, false)
        val history = instrumentation.startActivitySync(Intent(context, SalesHistoryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var refundActivity: Activity? = null
        try {
            fun awaitNode(prefix: String? = null, hint: String? = null): AccessibilityNodeInfo {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (node == null) return null
                        val text = node.text?.toString().orEmpty()
                        val nodeHint = node.hintText?.toString().orEmpty()
                        if ((prefix == null || text.startsWith(prefix, ignoreCase = true)) &&
                            (hint == null || nodeHint.startsWith(hint, ignoreCase = true))) return node
                        for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
                        return null
                    }
                    find(root)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Sales history/refund UI item not found: ${prefix ?: hint}")
            }
            fun awaitTextContaining(fragment: String): AccessibilityNodeInfo {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (node == null) return null
                        if (node.text?.toString()?.contains(fragment, ignoreCase = true) == true) return node
                        for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
                        return null
                    }
                    find(root)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Updated refund balance was not rendered: $fragment")
            }
            fun awaitChecked(prefix: String): AccessibilityNodeInfo {
                repeat(100) {
                    val node = awaitNode(prefix = prefix)
                    if (node.isChecked) return node
                    instrumentation.waitForIdleSync()
                    Thread.sleep(100)
                }
                return awaitNode(prefix = prefix).also {
                    assertTrue("Expected checked accessibility control: $prefix", it.isChecked)
                }
            }
            fun click(prefix: String) {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun activate(node: AccessibilityNodeInfo?): Boolean {
                        if (node == null) return false
                        val text = node.text?.toString().orEmpty()
                        if (text.startsWith(prefix, ignoreCase = true)) {
                            var target: AccessibilityNodeInfo? = node
                            while (target != null) {
                                if (target.isClickable && target.isEnabled &&
                                    target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                                target = target.parent
                            }
                        }
                        for (index in 0 until node.childCount) if (activate(node.getChild(index))) return true
                        return false
                    }
                    if (activate(root)) return
                    Thread.sleep(100)
                }
                assertTrue("Could not activate UI control: $prefix", false)
            }

            click("Refund / correct this order")
            refundActivity = instrumentation.waitForMonitorWithTimeout(monitor, 5_000)
            assertNotNull("Sales History should route into CT-12", refundActivity)
            click("Return delivered item(s)")
            val reason = awaitNode(hint = "Required return/correction reason")
            assertTrue("Refund reason should accept focus", reason.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val reasonArgs = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Damaged sealed cup") }
            assertTrue("Refund reason should accept text", reason.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, reasonArgs))
            assertTrue("Refund reason should be visible", awaitNode(prefix = "Damaged sealed cup").text.toString().contains("Damaged sealed cup"))
            instrumentation.runOnMainSync {
                val imm = refundActivity!!.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(refundActivity!!.window.decorView.windowToken, 0)
            }
            instrumentation.waitForIdleSync()
            val cashConfirmed = awaitNode(prefix = "I confirm any cash refund was handed to the customer")
            assertFalse("This item return is fully allocated to the open Udhar balance; no cash payout should be declared.", cashConfirmed.isChecked)
            click("Review")
            click("Record audited refund")

            awaitNode(prefix = "Refund & Correction")
            val refreshedBalance = awaitTextContaining("refunded \u20B912.00")
            assertTrue(refreshedBalance.text.toString().contains("due \u20B90.00"))
            val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val refunded = reopened.allOrders().single { it.number == orderNumber }
            assertEquals(1200, refunded.refundedPaise)
            assertEquals(500, refunded.paidPaise)
            assertEquals(700, refunded.creditPaise)
            assertEquals(0, refunded.duePaise)
            assertEquals(1, refunded.lines.single().refundedQuantity)
            assertEquals(700, reopened.creditBalance("history-refund-customer"))
            assertEquals(8, reopened.stockLevels()["history_refund_tea"])
            assertEquals(-2, reopened.stockMovements().single { it.reason == "quick_sale" }.quantityDelta)
            assertTrue(reopened.stockMovements().none { it.reason == "refund_restock" })
            assertTrue(reopened.paymentHistory().any { it.orderNumber == orderNumber && it.kind == "credit_reversal" && it.amountPaise == -1200 })
            assertTrue("No cash payout is due while this refund is allocated to credit", reopened.paymentHistory().none { it.orderNumber == orderNumber && it.kind == "cash_refund" })
            assertTrue(reopened.auditEvents().any { it.contains("refund") && it.contains("1200") })
            reopened.close()

            click("Goodwill / amount correction")
            val correctionAmount = awaitNode(hint = "Amount in ₹ (up to 2 decimals)")
            assertTrue("Correction amount should accept focus", correctionAmount.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val amountArgs = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "8.00") }
            assertTrue("Correction amount should accept text", correctionAmount.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, amountArgs))
            val correctionReason = awaitNode(hint = "Required correction reason")
            assertTrue("Correction reason should accept focus", correctionReason.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val correctionReasonArgs = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Approved split-tender cash correction") }
            assertTrue("Correction reason should accept text", correctionReason.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, correctionReasonArgs))
            instrumentation.runOnMainSync {
                val imm = refundActivity!!.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                imm.hideSoftInputFromWindow(refundActivity!!.window.decorView.windowToken, 0)
            }
            instrumentation.waitForIdleSync()
            val cashPayoutConfirmation = awaitNode(prefix = "I confirm any cash refund was handed to the customer")
            assertTrue("Cash payout needs explicit staff confirmation", cashPayoutConfirmation.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            awaitChecked("I confirm any cash refund was handed to the customer")
            click("Review")
            click("Record audited correction")

            awaitNode(prefix = "Refund & Correction")
            val finalBalance = awaitTextContaining("refunded ₹20.00")
            assertTrue(finalBalance.text.toString().contains("paid ₹4.00"))
            assertTrue(finalBalance.text.toString().contains("Udhar ₹0.00"))
            assertTrue(finalBalance.text.toString().contains("due ₹0.00"))
            val fullyCorrected = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val finalOrder = fullyCorrected.allOrders().single { it.number == orderNumber }
            assertEquals(2000, finalOrder.refundedPaise)
            assertEquals(400, finalOrder.paidPaise)
            assertEquals(0, finalOrder.creditPaise)
            assertEquals(0, fullyCorrected.creditBalance("history-refund-customer"))
            assertTrue(fullyCorrected.paymentHistory().any { it.orderNumber == orderNumber && it.kind == "credit_reversal" && it.amountPaise == -700 })
            assertTrue(fullyCorrected.paymentHistory().any { it.orderNumber == orderNumber && it.kind == "cash_refund" && it.amountPaise == -100 })
            assertEquals(8, fullyCorrected.stockLevels()["history_refund_tea"])
            assertTrue(fullyCorrected.auditEvents().any { it.contains("refund") && it.contains("800") })
            fullyCorrected.close()
        } finally {
            instrumentation.runOnMainSync {
                refundActivity?.finish()
                history.finish()
            }
            instrumentation.removeMonitor(monitor)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun pendingUpiRefundFromCt12CancelsAttemptWithoutInventingCashCollectionOrRefund() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val seed = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        val productSave = seed.saveProduct(TapriProduct("ct12_upi_refund_tea", "CT12 UPI Refund Tea", "Chai", 1200, priceConfirmed = true))
        assertTrue("Unexpected product-save result: $productSave", productSave.contains("Product saved"))
        assertTrue(seed.confirmOpeningStock("ct12_upi_refund_tea", 5, "synthetic pending UPI refund stock", "ct12-upi-refund-stock").contains("5 units"))
        assertTrue(seed.quickSale(listOf("ct12_upi_refund_tea" to 1), "upi_pending", commandId = "ct12-upi-refund-sale").startsWith("Quick sale"))
        val orderNumber = seed.allOrders().single().number
        assertEquals(Payment.UPI_PENDING, seed.allOrders().single().payment)
        seed.close()
        LocalSessionState.establishStaff("ct12-upi-manager", "Synthetic UPI Refund Manager", StaffRole.MANAGER)

        val activity = instrumentation.startActivitySync(Intent(context, RefundCorrectionActivity::class.java)
            .putExtra(RefundCorrectionActivity.EXTRA_ORDER_NUMBER, orderNumber)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
                fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if (node == null) return null
                    if (predicate(node)) return node
                    for (index in 0 until node.childCount) visit(node.getChild(index))?.let { return it }
                    return null
                }
                return visit(instrumentation.uiAutomation.rootInActiveWindow)
            }
            fun awaitNode(predicate: (AccessibilityNodeInfo) -> Boolean, description: String): AccessibilityNodeInfo {
                repeat(100) {
                    findNode(predicate)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("CT-12 control not found: $description")
            }
            fun click(prefix: String) {
                val node = awaitNode({ it.text?.toString()?.startsWith(prefix, ignoreCase = true) == true }, prefix)
                var target: AccessibilityNodeInfo? = node
                while (target != null) {
                    if (target.isClickable && target.isEnabled && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                    target = target.parent
                }
                throw AssertionError("CT-12 control was not clickable: $prefix")
            }
            click("Goodwill / amount correction")
            val amount = awaitNode({ it.hintText?.toString()?.startsWith("Amount in") == true }, "amount entry")
            assertTrue(amount.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(amount.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "12.00")
            }))
            val reason = awaitNode({ it.hintText?.toString() == "Required correction reason" }, "correction reason")
            assertTrue(reason.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(reason.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Cancel uncollected UPI order")
            }))
            instrumentation.runOnMainSync {
                val manager = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
                manager.hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
            }
            instrumentation.waitForIdleSync()
            val cashConfirmation = awaitNode({ it.text?.toString()?.startsWith("I confirm any cash refund") == true }, "cash refund confirmation")
            assertFalse("An uncollected UPI attempt must not request cash payout confirmation", cashConfirmation.isChecked)
            click("Review")
            click("Record audited correction")
            awaitNode({ it.text?.toString()?.contains("refunded ₹12.00") == true }, "refreshed refunded order")

            val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val order = reopened.allOrders().single { it.number == orderNumber }
            assertEquals(1200, order.refundedPaise)
            assertEquals(0, order.paidPaise)
            assertEquals(0, order.duePaise)
            assertEquals(Payment.CANCELLED, order.payment)
            assertEquals(1200, reopened.paymentHistory().single { it.orderNumber == orderNumber && it.kind == "payment_attempt" }.amountPaise)
            assertEquals("pending", reopened.paymentHistory().single { it.orderNumber == orderNumber && it.kind == "payment_attempt" }.status)
            assertTrue(reopened.paymentHistory().any { it.orderNumber == orderNumber && it.kind == "payment_attempt_cancelled" && it.status == "cancelled" && it.amountPaise == 0 })
            assertTrue(reopened.paymentHistory().none { it.orderNumber == orderNumber && it.amountPaise > 0 && it.status in setOf("staff_declared", "verified") })
            assertTrue(reopened.paymentHistory().none { it.orderNumber == orderNumber && it.kind == "cash_refund" })
            assertTrue(reopened.paymentHistory().none { it.orderNumber == orderNumber && it.kind == "credit_reversal" })
            assertEquals(4, reopened.stockLevels()["ct12_upi_refund_tea"])
            assertTrue(reopened.stockMovements().none { it.reason == "refund_restock" })
            assertTrue(reopened.auditEvents().any { it.contains("Cancel uncollected UPI order") && it.contains("uncollected=1200p") })
            reopened.close()
        } finally {
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.clear() }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun salesHistorySearchFiltersPersistedOrdersAndPaymentStatesWithoutMutation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context))
        val samosaProduct = model.products().first { it.productId == "samosa" }
        assertTrue(model.saveProduct(samosaProduct.copy(unitLabel = "piece")).contains("Product saved"))
        model.confirmOpeningStock("chai", 10, "CT-11 search synthetic stock", "ct11-search-stock-chai")
        model.confirmOpeningStock("samosa", 10, "CT-11 search synthetic stock", "ct11-search-stock-samosa")
        assertTrue(model.quickSale(listOf("chai" to 1), "cash", commandId = "ct11-search-cash").startsWith("Quick sale"))
        val cashOrder = model.allOrders().first().number
        val cashOrderCreatedAt = model.allOrders().first().createdAtEpochMs
        assertTrue(model.quickSale(listOf("samosa" to 1), "upi_pending", commandId = "ct11-search-upi").startsWith("Quick sale"))
        val upiOrder = model.allOrders().first().number
        val upiOrderCreatedAt = model.allOrders().first().createdAtEpochMs
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, SalesHistoryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var search: EditText? = null
        var dateBasisButton: Button? = null
        val strings = mutableListOf<String>()
        fun collect(view: View) {
            if (view is EditText && view.contentDescription == "Search sales history") search = view
            if (view is Button && view.text.toString().startsWith("Date basis:")) dateBasisButton = view
            if (view is TextView) strings += view.text.toString()
            if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
        }
        instrumentation.runOnMainSync { collect(activity.findViewById(android.R.id.content)) }
        assertTrue("History search should be present", search != null)
        assertTrue(strings.any { it == "From date" })
        assertTrue(strings.any { it == "Through date" })
        assertTrue(strings.any { it.contains("when an order was created or when a payment event was recorded") })
        assertTrue(strings.any { it == "All order dates" })
        assertTrue("Date basis control should be present", dateBasisButton != null)
        instrumentation.runOnMainSync { dateBasisButton!!.performClick() }
        strings.clear()
        instrumentation.runOnMainSync { collect(activity.findViewById(android.R.id.content)) }
        assertTrue(strings.any { it == "All payment-event dates" })
        assertTrue(strings.any { it.contains("Order #$cashOrder") } && strings.any { it.contains("Order #$upiOrder") })
        instrumentation.runOnMainSync { dateBasisButton!!.performClick() }
        assertTrue(strings.any { it.contains("Order date:") })
        instrumentation.runOnMainSync { search!!.setText("samosa") }
        strings.clear()
        instrumentation.runOnMainSync { collect(activity.findViewById(android.R.id.content)) }
        assertTrue(strings.any { it.contains("Order #$upiOrder") })
        assertTrue("History should display the configured sale unit", strings.any { it.contains("piece × Samosa") })
        assertTrue(strings.none { it.contains("Order #$cashOrder") })
        assertTrue(strings.any { it.contains("UPI") || it.contains("upi") })
        assertTrue("History should show the saved payment-event time", strings.any { it.contains("Recorded:") })

        instrumentation.runOnMainSync { search!!.setText("no matching product") }
        strings.clear()
        instrumentation.runOnMainSync { collect(activity.findViewById(android.R.id.content)) }
        assertTrue(strings.any { it.contains("No orders match the current filters") })
        val after = CounterModel(SqliteCounterPersistence(context))
        assertEquals(2, after.allOrders().size)
        assertEquals(upiOrder, after.allOrders().first().number)
        assertEquals(upiOrderCreatedAt, after.allOrders().first().createdAtEpochMs)
        assertEquals(cashOrderCreatedAt, after.allOrders().last().createdAtEpochMs)
        after.close()
        instrumentation.runOnMainSync { activity.finish() }
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun paymentScreenShowsPendingUpiAsUnverifiedAndOffersStaffDeclaredFollowUp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("chai", "Test Chai", "Tea", 1000, priceConfirmed = true)).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("chai", 10, "CT-10 payment fixture", "ct10-opening").contains("10 units"))
        assertTrue(model.quickSale(listOf("chai" to 2), "upi_pending", commandId = "ct10-upi-order").startsWith("Quick sale"))
        val orderNumber = model.allOrders().single().number
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, PaymentActivity::class.java)
            .putExtra(PaymentActivity.EXTRA_ORDER_NUMBER, orderNumber).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val strings = mutableListOf<String>()
        fun collect(view: View) {
            if (view is TextView) strings += view.text.toString()
            if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
        }
        instrumentation.runOnMainSync { collect(activity.findViewById(android.R.id.content)) }
        assertTrue(strings.any { it.contains("Payments · CT-10") })
        assertTrue(strings.any { it.contains("UPI receipt not verified") })
        assertTrue(strings.any { it == "Record UPI received · staff-declared" })
        assertTrue(strings.any { it.contains("provider verification is not integrated") })
        val after = CounterModel(SqliteCounterPersistence(context))
        assertEquals(Payment.UPI_PENDING, after.allOrders().single().payment)
        assertEquals(0, after.allOrders().single().paidPaise)
        assertEquals(1, after.paymentHistory().count { it.status == "pending" })
        after.close()
        instrumentation.runOnMainSync { activity.finish() }
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun staffDeclaredUpiReceiptPersistsAttemptCancellationAndCannotDuplicateAfterRestart() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        var model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("chai", "Test Chai", "Tea", 1000, priceConfirmed = true)).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("chai", 10, "CT-10 UPI persistence fixture", "ct10-upi-stock").contains("10 units"))
        assertTrue(model.quickSale(listOf("chai" to 2), "upi_pending", commandId = "ct10-upi-sale").startsWith("Quick sale"))
        val order = model.allOrders().single()
        val attempt = model.paymentHistory().single { it.method == "upi" && it.status == "pending" }
        assertTrue(model.recordUpiReceived(order.number, 750, "ct10-upi-received", order.revision).contains("not provider-verified"))
        model.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        val restored = model.allOrders().single()
        assertEquals(1250, restored.duePaise)
        assertEquals(750, restored.paidPaise)
        assertEquals(Payment.PARTIALLY_PAID, restored.payment)
        val cancelled = model.paymentHistory().single { it.kind == "payment_attempt_cancelled" }
        assertEquals(attempt.entryId, cancelled.relatedEntryId)
        val receipt = model.paymentHistory().single { it.entryId == "ct10-upi-received" }
        assertEquals("upi", receipt.method)
        assertEquals("staff_declared", receipt.status)
        assertEquals(0, model.paymentHistory().count { it.status == "verified" })
        assertEquals("Duplicate command ignored.", model.recordUpiReceived(restored.number, 750, "ct10-upi-received", restored.revision))
        assertEquals(750, model.allOrders().single().paidPaise)
        assertEquals(1, model.paymentHistory().count { it.entryId == "ct10-upi-received" })
        model.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun paymentScreenConfirmsAndRecordsPartialStaffDeclaredUpiReceipt() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("chai", "Test Chai", "Tea", 1000, priceConfirmed = true)).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("chai", 10, "CT-10 UI receipt fixture", "ct10-ui-opening").contains("10 units"))
        assertTrue(model.quickSale(listOf("chai" to 2), "upi_pending", commandId = "ct10-ui-upi-order").startsWith("Quick sale"))
        val order = model.allOrders().single()
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, PaymentActivity::class.java)
            .putExtra(PaymentActivity.EXTRA_ORDER_NUMBER, order.number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitNode(textPrefix: String? = null, className: String? = null): AccessibilityNodeInfo {
                var lastTree = "<no active window>"
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    var selected: AccessibilityNodeInfo? = null
                    if (root != null) {
                        val labels = mutableListOf<String>()
                        fun collect(node: AccessibilityNodeInfo) {
                            val value = node.text?.toString()
                            value?.let(labels::add)
                            if (selected == null && (if (textPrefix != null) value?.startsWith(textPrefix, ignoreCase = true) == true
                                else node.className?.toString() == className)) selected = node
                            for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
                        }
                        collect(root)
                        lastTree = labels.joinToString(" | ")
                    }
                    selected?.let { return it }
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Accessibility node not found: text=$textPrefix class=$className; current UI: $lastTree")
            }
            fun clickText(prefix: String) {
                val node = awaitNode(textPrefix = prefix)
                assertTrue("Expected clickable accessibility node for $prefix", node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }

            clickText("Record UPI received")
            val amount = awaitNode(className = EditText::class.java.name)
            val input = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "7.50") }
            assertTrue("Amount field should accept accessibility text entry", amount.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, input))
            clickText("Continue")
            clickText("Record staff-declared receipt")

            var receipt: PaymentEntry? = null
            for (attempt in 0 until 100) {
                val reopened = CounterModel(SqliteCounterPersistence(context))
                receipt = reopened.paymentHistory().firstOrNull { it.method == "upi" && it.status == "staff_declared" }
                reopened.close()
                if (receipt != null) break
                Thread.sleep(100)
            }
            assertNotNull("Confirmed payment UI should append a receipt", receipt)
            assertEquals("upi", receipt!!.method)
            assertEquals("staff_declared", receipt!!.status)
            val verified = CounterModel(SqliteCounterPersistence(context))
            assertEquals(750, verified.allOrders().single().paidPaise)
            assertEquals(Payment.PARTIALLY_PAID, verified.allOrders().single().payment)
            assertEquals(0, verified.paymentHistory().count { it.status == "verified" })
            assertEquals(1, verified.paymentHistory().count { it.kind == "payment_attempt_cancelled" })
            verified.close()
        } finally {
            instrumentation.runOnMainSync {
                (activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
                activity.window.decorView.clearFocus()
                activity.finish()
            }
            Thread.sleep(300)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun paymentScreenConfirmsAndAtomicallyRecordsCashUdharSplit() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("chai", "Test Chai", "Tea", 1500, priceConfirmed = true)).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("chai", 10, "CT-10 split UI fixture", "ct10-split-opening").contains("10 units"))
        assertTrue(model.saveCustomerProfile(CustomerProfile("ramesh-ct10", "Ramesh CT10")).contains("saved"))
        assertTrue(model.apply("ct10-split-create", ProposedCommand("create", null, "Create synthetic order", "chai")).contains("created"))
        assertTrue(model.apply("ct10-split-ready", ProposedCommand("ready", 12, "Ready order")).contains("ready"))
        assertTrue(model.apply("ct10-split-given", ProposedCommand("given", 12, "Hand over order")).contains("given"))
        val orderNumber = model.allOrders().single().number
        val stockBefore = model.stockLevels()["chai"]
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, PaymentActivity::class.java)
            .putExtra(PaymentActivity.EXTRA_ORDER_NUMBER, orderNumber).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitNode(prefix: String? = null, hint: String? = null, className: String? = null): AccessibilityNodeInfo {
                var lastTree = "<no active window>"
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    var selected: AccessibilityNodeInfo? = null
                    if (root != null) {
                        val labels = mutableListOf<String>()
                        fun collect(node: AccessibilityNodeInfo) {
                            node.text?.toString()?.let(labels::add)
                            node.hintText?.toString()?.let(labels::add)
                            if (selected == null && (if (prefix != null) node.text?.toString()?.startsWith(prefix, true) == true
                                else if (hint != null) node.hintText?.toString()?.equals(hint, true) == true
                                else node.className?.toString() == className)) selected = node
                            for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
                        }
                        collect(root)
                        lastTree = labels.joinToString(" | ")
                    }
                    selected?.let { return it }
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Accessibility node not found: prefix=$prefix hint=$hint class=$className; UI=$lastTree")
            }
            fun clickText(prefix: String) {
                val node = awaitNode(prefix = prefix)
                // Wait for dialog/window animations to finish before injecting
                // a screen tap; the emulator can expose the next label early.
                Thread.sleep(300)
                val bounds = android.graphics.Rect()
                node.getBoundsInScreen(bounds)
                assertTrue("No visible bounds for $prefix: $bounds", !bounds.isEmpty)
                val automation = instrumentation.uiAutomation
                val now = android.os.SystemClock.uptimeMillis()
                val x = bounds.exactCenterX()
                val y = bounds.exactCenterY()
                val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
                val up = MotionEvent.obtain(now, now + 80, MotionEvent.ACTION_UP, x, y, 0)
                try {
                    assertTrue("Could not tap $prefix", automation.injectInputEvent(down, true))
                    assertTrue("Could not release tap $prefix", automation.injectInputEvent(up, true))
                } finally {
                    down.recycle()
                    up.recycle()
                }
                Thread.sleep(300)
            }
            fun enterAmount(value: String) {
                val field = awaitNode(hint = "Cash received in rupees", className = EditText::class.java.name)
                assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }))
            }

            clickText("Split cash + Udhar")
            clickText("Ramesh CT10")
            enterAmount("5.00")
            clickText("Review split")
            clickText("Record split")

            var saved: CounterOrder? = null
            for (attempt in 0 until 100) {
                val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
                saved = reopened.allOrders().singleOrNull { it.number == orderNumber }
                val complete = saved?.payment == Payment.SPLIT && reopened.paymentHistory().count { it.orderNumber == orderNumber } == 2
                reopened.close()
                if (complete) break
                Thread.sleep(100)
            }
            assertEquals(Payment.SPLIT, saved?.payment)
            val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val result = reopened.allOrders().single { it.number == orderNumber }
            assertEquals(0, result.duePaise)
            assertEquals(500, result.paidPaise)
            assertEquals(1000, result.creditPaise)
            assertEquals(1000, reopened.creditBalance("ramesh-ct10"))
            assertEquals("staff_declared", reopened.paymentHistory().single { it.method == "cash" }.status)
            assertEquals("receivable", reopened.paymentHistory().single { it.method == "udhar" }.status)
            assertEquals(0, reopened.paymentHistory().count { it.status == "verified" })
            assertEquals(stockBefore, reopened.stockLevels()["chai"])
            assertEquals(1, reopened.auditEvents().count { it.contains("cash_udhar_split #$orderNumber") })
            reopened.close()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun paymentScreenConfirmsAndPersistsCashPlusObservedUpiSplit() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val setup = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(setup.saveProduct(TapriProduct("chai", "Test Chai", "Tea", 1500, priceConfirmed = true)).contains("Product saved"))
        assertTrue(setup.confirmOpeningStock("chai", 10, "CT-10 observed UPI split fixture", "ct10-observed-split-stock").contains("10 units"))
        assertTrue(setup.apply("ct10-observed-split-create", ProposedCommand("create", null, "Create synthetic order", "chai")).contains("created"))
        assertTrue(setup.apply("ct10-observed-split-ready", ProposedCommand("ready", 12, "Ready order")).contains("ready"))
        assertTrue(setup.apply("ct10-observed-split-given", ProposedCommand("given", 12, "Hand over order")).contains("given"))
        val order = setup.allOrders().single()
        val stockBefore = setup.stockLevels()["chai"]
        setup.close()

        val activity = instrumentation.startActivitySync(Intent(context, PaymentActivity::class.java)
            .putExtra(PaymentActivity.EXTRA_ORDER_NUMBER, order.number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitNode(prefix: String? = null, hint: String? = null, className: String? = null): AccessibilityNodeInfo {
                var lastTree = "<no active window>"
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    var selected: AccessibilityNodeInfo? = null
                    if (root != null) {
                        fun collect(node: AccessibilityNodeInfo) {
                            if (selected == null && (if (prefix != null) node.text?.toString()?.startsWith(prefix, true) == true
                                else if (hint != null) node.hintText?.toString()?.equals(hint, true) == true
                                else node.className?.toString() == className)) selected = node
                            for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
                        }
                        collect(root)
                        lastTree = root.toString()
                    }
                    selected?.let { return it }
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Accessibility node not found: prefix=$prefix hint=$hint class=$className; UI=$lastTree")
            }
            fun clickText(prefix: String) {
                val node = awaitNode(prefix = prefix)
                Thread.sleep(300)
                val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
                assertFalse("No visible bounds for $prefix", bounds.isEmpty)
                val now = android.os.SystemClock.uptimeMillis()
                val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, bounds.exactCenterX(), bounds.exactCenterY(), 0)
                val up = MotionEvent.obtain(now, now + 80, MotionEvent.ACTION_UP, bounds.exactCenterX(), bounds.exactCenterY(), 0)
                try {
                    assertTrue(instrumentation.uiAutomation.injectInputEvent(down, true))
                    assertTrue(instrumentation.uiAutomation.injectInputEvent(up, true))
                } finally { down.recycle(); up.recycle() }
                Thread.sleep(300)
            }

            clickText("Split cash + UPI received")
            val input = awaitNode(hint = "Cash received in rupees", className = EditText::class.java.name)
            assertTrue(input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "5.00")
            }))
            clickText("Review split")
            assertEquals("Confirm staff-declared split", awaitNode(prefix = "Confirm staff-declared split").text.toString())
            clickText("Record observed payments")

            var result: CounterModel? = null
            for (attempt in 0 until 100) {
                result?.close()
                result = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
                if (result.paymentHistory().count { it.orderNumber == order.number } == 2) break
                Thread.sleep(100)
            }
            val persisted = result!!
            val settled = persisted.allOrders().single { it.number == order.number }
            assertEquals(0, settled.duePaise)
            assertEquals(1500, settled.paidPaise)
            assertEquals(Payment.STAFF_DECLARED, settled.payment)
            assertEquals(setOf("cash", "upi"), persisted.paymentHistory().map { it.method }.toSet())
            assertTrue(persisted.paymentHistory().all { it.status == "staff_declared" })
            assertEquals(0, persisted.paymentHistory().count { it.status == "verified" || it.status == "pending" })
            assertEquals(stockBefore, persisted.stockLevels()["chai"])
            assertEquals(1, persisted.auditEvents().count { it.contains("cash_upi_received_split #${order.number}") })
            persisted.close()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun paymentScreenRecordsCashPlusUpiPendingAndResolvesItWithoutFalseVerification() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("chai", "Test Chai", "Tea", 1000, priceConfirmed = true)).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("chai", 10, "CT-10 cash UPI fixture", "ct10-cash-upi-opening").contains("10 units"))
        assertTrue(model.apply("ct10-cash-upi-create", ProposedCommand("create", null, "Create cash UPI order", "chai", 2)).contains("created"))
        assertTrue(model.apply("ct10-cash-upi-ready", ProposedCommand("ready", 12, "Ready cash UPI order")).contains("ready"))
        assertTrue(model.apply("ct10-cash-upi-given", ProposedCommand("given", 12, "Hand over cash UPI order")).contains("given"))
        val order = model.allOrders().single()
        val stockBefore = model.stockLevels()["chai"]
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, PaymentActivity::class.java)
            .putExtra(PaymentActivity.EXTRA_ORDER_NUMBER, order.number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var followupActivity: Activity? = null
        try {
            fun awaitNode(prefix: String? = null, hint: String? = null, className: String? = null): AccessibilityNodeInfo {
                var lastTree = "<no active window>"
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    var selected: AccessibilityNodeInfo? = null
                    if (root != null) {
                        val labels = mutableListOf<String>()
                        fun collect(node: AccessibilityNodeInfo) {
                            node.text?.toString()?.let(labels::add)
                            node.hintText?.toString()?.let(labels::add)
                            if (selected == null && (if (prefix != null) node.text?.toString()?.startsWith(prefix, true) == true
                                else if (hint != null) node.hintText?.toString()?.equals(hint, true) == true
                                else node.className?.toString() == className)) selected = node
                            for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
                        }
                        collect(root)
                        lastTree = labels.joinToString(" | ")
                    }
                    selected?.let { return it }
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Accessibility node not found: prefix=$prefix hint=$hint class=$className; UI=$lastTree")
            }
            fun clickText(prefix: String) { assertTrue(awaitNode(prefix = prefix).performAction(AccessibilityNodeInfo.ACTION_CLICK)) }
            fun enterCash(value: String) {
                val field = awaitNode(hint = "Cash received in rupees", className = EditText::class.java.name)
                assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }))
            }

            clickText("Split cash + UPI pending")
            enterCash("5.00")
            clickText("Review split")
            clickText("Record split")

            val splitScreen = mutableListOf<String>()
            fun collectSplitScreen(view: View) {
                if (view is TextView) splitScreen += view.text.toString()
                if (view is ViewGroup) for (index in 0 until view.childCount) collectSplitScreen(view.getChildAt(index))
            }
            instrumentation.runOnMainSync { collectSplitScreen(activity.window.decorView) }
            assertTrue("Payment screen should show pending state after split: $splitScreen", splitScreen.any { it.contains("UPI_PENDING") })
            instrumentation.runOnMainSync { activity.finish() }
            Thread.sleep(250)

            var saved = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            var recorded = saved.allOrders().single { it.number == order.number }
            assertEquals("Saved split should persist after activity restart: $recorded payments=${saved.paymentHistory()} audit=${saved.auditEvents()}", Payment.UPI_PENDING, recorded.payment)
            assertEquals(500, recorded.paidPaise)
            assertEquals(1500, recorded.duePaise)
            assertEquals(500, saved.paymentHistory().single { it.method == "cash" }.amountPaise)
            val attempt = saved.paymentHistory().single { it.method == "upi" && it.status == "pending" }
            assertEquals(1500, attempt.amountPaise)
            assertEquals(0, saved.paymentHistory().count { it.status == "verified" })
            saved.close()

            followupActivity = instrumentation.startActivitySync(Intent(context, PaymentActivity::class.java)
                .putExtra(PaymentActivity.EXTRA_ORDER_NUMBER, order.number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            clickText("Record UPI received")
            clickText("Continue")
            clickText("Record staff-declared receipt")
            instrumentation.runOnMainSync { followupActivity?.finish() }
            Thread.sleep(250)
            saved = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            recorded = saved.allOrders().single { it.number == order.number }
            assertEquals(Payment.STAFF_DECLARED, recorded.payment)
            assertEquals(2000, recorded.paidPaise)
            assertEquals(0, recorded.duePaise)
            assertEquals(attempt.entryId, saved.paymentHistory().single { it.kind == "payment_attempt_cancelled" }.relatedEntryId)
            assertEquals(0, saved.paymentHistory().count { it.status == "verified" })
            assertEquals(stockBefore, saved.stockLevels()["chai"])
            assertEquals(1, saved.auditEvents().count { it.contains("cash_upi_pending_split #${order.number}") })
            saved.close()
        } finally {
            instrumentation.runOnMainSync {
                (activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
                activity.window.decorView.clearFocus()
                activity.finish()
                followupActivity?.finish()
            }
            Thread.sleep(300)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun paymentScreenConfirmsDirectUpiAsStaffDeclaredWithoutPendingOrVerifiedState() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("chai", "Test Chai", "Tea", 1000, priceConfirmed = true)).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("chai", 10, "CT-10 direct UPI fixture", "ct10-direct-upi-opening").contains("10 units"))
        assertTrue(model.apply("ct10-direct-upi-create", ProposedCommand("create", null, "Create direct UPI order", "chai", 2)).contains("created"))
        assertTrue(model.apply("ct10-direct-upi-ready", ProposedCommand("ready", 12, "Ready direct UPI order")).contains("ready"))
        assertTrue(model.apply("ct10-direct-upi-given", ProposedCommand("given", 12, "Hand over direct UPI order")).contains("given"))
        val order = model.allOrders().single()
        val stockBefore = model.stockLevels()["chai"]
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, PaymentActivity::class.java)
            .putExtra(PaymentActivity.EXTRA_ORDER_NUMBER, order.number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitNode(prefix: String? = null, hint: String? = null, className: String? = null): AccessibilityNodeInfo {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    var selected: AccessibilityNodeInfo? = null
                    fun collect(node: AccessibilityNodeInfo) {
                        if (selected == null && (if (prefix != null) node.text?.toString()?.startsWith(prefix, true) == true
                            else if (hint != null) node.hintText?.toString()?.equals(hint, true) == true
                            else node.className?.toString() == className)) selected = node
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
                    }
                    root?.let(::collect)
                    selected?.let { return it }
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Payment UI node not found: prefix=$prefix hint=$hint class=$className")
            }
            fun clickText(prefix: String) { assertTrue(awaitNode(prefix = prefix).performAction(AccessibilityNodeInfo.ACTION_CLICK)) }
            clickText("Record UPI received · staff-declared")
            val amount = awaitNode(className = EditText::class.java.name)
            assertTrue(amount.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "5.00")
            }))
            clickText("Continue")
            clickText("Record staff-declared receipt")
            instrumentation.runOnMainSync { activity.finish() }
            Thread.sleep(250)

            val restored = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val paidOrder = restored.allOrders().single { it.number == order.number }
            assertEquals(Payment.PARTIALLY_PAID, paidOrder.payment)
            assertEquals(500, paidOrder.paidPaise)
            assertEquals(1500, paidOrder.duePaise)
            val receipt = restored.paymentHistory().single()
            assertEquals("upi", receipt.method)
            assertEquals("staff_declared", receipt.status)
            assertEquals("order_collection", receipt.kind)
            assertEquals(0, restored.paymentHistory().count { it.status == "pending" || it.status == "verified" })
            assertEquals(stockBefore, restored.stockLevels()["chai"])
            assertEquals(1, restored.auditEvents().count { it.contains("upi_direct #${order.number}") })
            restored.close()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun paymentScreenHistoryShowsCashAndCreditEvidenceWithoutClaimingVerification() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("chai", "Test Chai", "Tea", 1500, priceConfirmed = true)).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("chai", 5, "CT-10 history fixture", "ct10-history-opening").contains("5 units"))
        assertTrue(model.apply("ct10-history-create", ProposedCommand("create", null, "Create history fixture", "chai", 2)).contains("created"))
        assertTrue(model.apply("ct10-history-ready", ProposedCommand("ready", 12, "Ready history fixture")).contains("ready"))
        assertTrue(model.apply("ct10-history-given", ProposedCommand("given", 12, "Hand over history fixture")).contains("given"))
        var order = model.allOrders().single()
        assertTrue(model.recordUpiPending(order.number, "ct10-history-upi-pending", order.revision).contains("UPI pending"))
        order = model.allOrders().single()
        assertTrue(model.recordUpiReceived(order.number, 500, "ct10-history-upi-received", order.revision).contains("not provider-verified"))
        order = model.allOrders().single()
        assertTrue(model.recordCashUdharSplit(order.number, 500, "history-customer", "ct10-history-split", order.revision).contains("Split recorded"))
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, PaymentActivity::class.java)
            .putExtra(PaymentActivity.EXTRA_ORDER_NUMBER, order.number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun findText(prefix: String): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
                fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    if (node.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) return node
                    for (index in 0 until node.childCount) node.getChild(index)?.let { search(it)?.let { found -> return found } }
                    return null
                }
                return search(root)
            }
            var historyButton: AccessibilityNodeInfo? = null
            for (attempt in 0 until 100) {
                historyButton = findText("Payment history")
                if (historyButton != null) break
                instrumentation.uiAutomation.rootInActiveWindow?.let(::scrollActiveWindowForward)
                Thread.sleep(100)
            }
            assertNotNull("Payment history action should be present", historyButton)
            assertTrue(historyButton!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            var visibleText = ""
            for (attempt in 0 until 100) {
                val root = instrumentation.uiAutomation.rootInActiveWindow
                val values = mutableListOf<String>()
                fun collect(node: AccessibilityNodeInfo) {
                    node.text?.toString()?.let(values::add)
                    for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
                }
                root?.let(::collect)
                visibleText = values.joinToString(" | ")
                if (visibleText.contains("staff-declared", true) && visibleText.contains("Udhar receivable", true)) break
                Thread.sleep(100)
            }
            assertTrue("History should disclose declared cash: $visibleText", visibleText.contains("Cash; staff-declared", true))
            assertTrue("History should identify credit as receivable: $visibleText", visibleText.contains("Udhar receivable; not collected", true))
            assertTrue("History should make provider verification status explicit: $visibleText", visibleText.contains("not provider-verified", true))
            assertTrue("History should show the cash amount: $visibleText", visibleText.contains("₹5.00"))
            assertTrue("History should show the receivable amount: $visibleText", visibleText.contains("₹20.00"))
            assertTrue("History should distinguish a staff-declared UPI receipt from external verification: $visibleText", visibleText.contains("UPI receipt; staff-declared, not provider-verified", true))
            assertFalse("The UI must not claim external payment verification", visibleText.contains("| verified", true))
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun dismissingRecoverySecretDialogReleasesBusyStateAndClearsFields() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val statusField = MainActivity::class.java.getDeclaredField("status").apply { isAccessible = true }
        var ready = false
        for (attempt in 0 until 120) {
            instrumentation.runOnMainSync { ready = runCatching { statusField.get(activity) != null }.getOrDefault(false) }
            if (ready) break
            Thread.sleep(100)
        }
        assertTrue("Counter activity should finish loading", ready)
        val busyField = MainActivity::class.java.getDeclaredField("recoveryBusy").apply { isAccessible = true }
        val setBusy = MainActivity::class.java.getDeclaredMethod("setRecoveryBusy", Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        val prompt = MainActivity::class.java.getDeclaredMethod(
            "promptRecoverySecret", String::class.java, Boolean::class.javaPrimitiveType, kotlin.jvm.functions.Function1::class.java
        ).apply { isAccessible = true }
        var callbackInvoked = false
        var dialog: AlertDialog? = null
        var busyAfterCancel = true
        var stillShowing = false
        instrumentation.runOnMainSync {
            setBusy.invoke(activity, true)
            val callback: (CharArray) -> Unit = { callbackInvoked = true }
            dialog = prompt.invoke(activity, "Verify encrypted backup", false, callback) as AlertDialog
            assertTrue("Secret entry dialog should be visible", dialog!!.isShowing)
            dialog!!.cancel()
        }
        for (attempt in 0 until 30) {
            instrumentation.runOnMainSync {
                busyAfterCancel = busyField.getBoolean(activity)
                stillShowing = dialog!!.isShowing
            }
            if (!busyAfterCancel) break
            Thread.sleep(100)
        }
        assertTrue("Cancelling secret entry must not execute a restore", !callbackInvoked)
        assertTrue("Dialog cancellation should dismiss the prompt", !stillShowing)
        assertTrue("Cancel/back/outside dismissal must release the temporary busy state (busy=$busyAfterCancel)", !busyAfterCancel)
        instrumentation.runOnMainSync { activity.finish() }
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun editingRecognizedTranscriptInvalidatesReviewedCommandUntilReproposed() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.clear()
        assertTrue(LocalOwnerAuth.enroll(context, "transcript-review-owner", "Transcript Review Owner", "Synthetic transcript review passphrase".toCharArray()))
        LocalSessionState.establish("Transcript Review Owner")
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = false).use { setup ->
            assertTrue(setup.saveProduct(TapriProduct("cutting_chai", "Cutting Chai", "Chai", 1000, true, true, true, listOf("cutting"))).startsWith("Product saved"))
        }
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val transcriptField = MainActivity::class.java.getDeclaredField("transcript").apply { isAccessible = true }
        val pendingField = MainActivity::class.java.getDeclaredField("pending").apply { isAccessible = true }
        val pendingIdField = MainActivity::class.java.getDeclaredField("pendingId").apply { isAccessible = true }
        val modelField = MainActivity::class.java.getDeclaredField("model").apply { isAccessible = true }
        val propose = MainActivity::class.java.getDeclaredMethod("propose").apply { isAccessible = true }
        val apply = MainActivity::class.java.getDeclaredMethod("applyPending").apply { isAccessible = true }
        try {
            var ready = false
            for (attempt in 0 until 120) {
                instrumentation.runOnMainSync { ready = runCatching { transcriptField.get(activity) != null }.getOrDefault(false) }
                if (ready) break
                Thread.sleep(100)
            }
            assertTrue("Counter screen should finish loading", ready)
            instrumentation.runOnMainSync {
                val transcript = transcriptField.get(activity) as EditText
                transcript.setText("Naya order, do cutting chai")
                propose.invoke(activity)
                assertNotNull("Initial transcript should produce a reviewed proposal", pendingField.get(activity))
                transcript.setText("Naya order, ek cutting chai")
                assertNull("Editing transcript must invalidate the stale proposal", pendingField.get(activity))
                apply.invoke(activity)
                assertTrue("Applying after edit must not create an order", (modelField.get(activity) as CounterModel).allOrders().isEmpty())
                propose.invoke(activity)
                assertNotNull("Edited transcript can be reviewed as a new proposal", pendingField.get(activity))
                apply.invoke(activity)
                val created = (modelField.get(activity) as CounterModel).allOrders().single()
                assertEquals(1, created.lines.single().quantity)
                val activeModel = modelField.get(activity) as CounterModel
                assertTrue(activeModel.apply("voice-reason-order", ProposedCommand("create", null, "synthetic correction test", "cutting_chai", 2)).contains("Order #13 created"))
                transcript.setText("Order 13 remove one cutting chai")
                propose.invoke(activity)
                val removal = pendingField.get(activity) as? ProposedCommand
                assertEquals("remove", removal?.type)
                assertEquals(13, removal?.orderNumber)
                pendingIdField.set(activity, "voice-reason-remove")
                apply.invoke(activity)
            }
            val ui = instrumentation.uiAutomation
            var reasonSet = false
            var continueClicked = false
            var visible = ""
            repeat(100) {
                if (!continueClicked) {
                    val root = ui.rootInActiveWindow
                    fun visit(node: AccessibilityNodeInfo) {
                        val text = node.text?.toString().orEmpty()
                        if (text.isNotBlank()) visible += "$text | "
                        if (!reasonSet && node.className == EditText::class.java.name && node.contentDescription == "Correction reason") {
                            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Customer changed mind") }
                            reasonSet = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                        } else if (reasonSet && text.equals("Continue", ignoreCase = true)) {
                            continueClicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        }
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::visit)
                    }
                    root?.let(::visit)
                    if (!continueClicked) Thread.sleep(100)
                }
            }
            assertTrue("Correction prompt must expose an explicit reason and continue action: $visible", reasonSet && continueClicked)
            instrumentation.waitForIdleSync()
            val afterCorrection = (modelField.get(activity) as CounterModel).allOrders().single { it.number == 13 }
            assertTrue("Voice removal applies only after its reason is reviewed", afterCorrection.lines.single { it.productId == "cutting_chai" }.quantity == 1)
            assertTrue((modelField.get(activity) as CounterModel).auditEvents().any { it.contains("remove #13") && it.contains("reason=Customer changed mind") })
        } finally {
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.clear() }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun voiceCounterAutoRearmsOnlyAfterManualReviewAndStopCancelsNextUtterance() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.clear()
        assertTrue(LocalOwnerAuth.enroll(context, "voice-rearm-owner", "Voice Rearm Owner", "Synthetic voice rearm passphrase".toCharArray()))
        LocalSessionState.establish("Voice Rearm Owner")
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = false).use { setup ->
            assertTrue(setup.saveProduct(TapriProduct("cutting_chai", "Cutting Chai", "Chai", 1000, true, true, true, listOf("cutting"))).startsWith("Product saved"))
        }
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val transcriptField = MainActivity::class.java.getDeclaredField("transcript").apply { isAccessible = true }
        val pendingField = MainActivity::class.java.getDeclaredField("pending").apply { isAccessible = true }
        val modelField = MainActivity::class.java.getDeclaredField("model").apply { isAccessible = true }
        val activeField = MainActivity::class.java.getDeclaredField("voiceSessionActive").apply { isAccessible = true }
        val sessionField = MainActivity::class.java.getDeclaredField("session").apply { isAccessible = true }
        val autoControlField = MainActivity::class.java.getDeclaredField("autoListenControl").apply { isAccessible = true }
        val handlerField = MainActivity::class.java.getDeclaredField("speechHandler").apply { isAccessible = true }
        val runnableField = MainActivity::class.java.getDeclaredField("restartUtterance").apply { isAccessible = true }
        val speechEvent = MainActivity::class.java.getDeclaredMethod("onSpeechEvent", SpeechInputEvent::class.java).apply { isAccessible = true }
        val propose = MainActivity::class.java.getDeclaredMethod("propose").apply { isAccessible = true }
        val apply = MainActivity::class.java.getDeclaredMethod("applyPending").apply { isAccessible = true }
        val stop = MainActivity::class.java.getDeclaredMethod("stopSession", String::class.java).apply { isAccessible = true }
        try {
            var ready = false
            repeat(120) {
                instrumentation.runOnMainSync { ready = runCatching { transcriptField.get(activity) != null }.getOrDefault(false) }
                if (ready) return@repeat
                Thread.sleep(100)
            }
            assertTrue("Counter screen should finish loading", ready)
            instrumentation.runOnMainSync {
                val autoControl = autoControlField.get(activity) as CheckBox
                assertFalse("Automatic repeated capture must be opt-in", autoControl.isChecked)
                assertTrue(autoControl.text.toString().contains("separate utterances"))
                autoControl.isChecked = true
                activeField.setBoolean(activity, true)
                (transcriptField.get(activity) as EditText).setText("Naya order, do cutting chai")
                propose.invoke(activity)
                assertNotNull("Speech text must wait for explicit review", pendingField.get(activity))
                assertFalse("Review alone must not start another capture", (handlerField.get(activity) as Handler).hasCallbacks(runnableField.get(activity) as Runnable))
                apply.invoke(activity)
                val orders = (modelField.get(activity) as CounterModel).allOrders()
                assertEquals("Manual Apply should create exactly one order", 1, orders.size)
                assertTrue("Apply may schedule only a separate next utterance", (handlerField.get(activity) as Handler).hasCallbacks(runnableField.get(activity) as Runnable))
                stop.invoke(activity, "Stopped")
                assertFalse("Stop must cancel the scheduled next utterance", (handlerField.get(activity) as Handler).hasCallbacks(runnableField.get(activity) as Runnable))
                assertFalse("Stop must close the operator session", activeField.getBoolean(activity))
                assertEquals("Stop must not duplicate the accepted order", 1, (modelField.get(activity) as CounterModel).allOrders().size)

                activeField.setBoolean(activity, true)
                repeat(3) { speechEvent.invoke(activity, SpeechInputEvent.Failure(android.speech.SpeechRecognizer.ERROR_NO_MATCH, "No speech match")) }
                assertTrue("The third consecutive miss may schedule one delayed retry", (handlerField.get(activity) as Handler).hasCallbacks(runnableField.get(activity) as Runnable))
                assertTrue("The third retry's delay must be clear in the status", (sessionField.get(activity) as String).contains("next separate capture in 4s"))
                speechEvent.invoke(activity, SpeechInputEvent.Failure(android.speech.SpeechRecognizer.ERROR_NO_MATCH, "No speech match"))
                assertFalse("A fourth consecutive miss must stop automatic capture", (handlerField.get(activity) as Handler).hasCallbacks(runnableField.get(activity) as Runnable))
                assertTrue("The UI must explain the retry cap", (sessionField.get(activity) as String).contains("automatic listening paused"))
                stop.invoke(activity, "Stopped")
                assertEquals("Recognition misses must not create business records", 1, (modelField.get(activity) as CounterModel).allOrders().size)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.clear() }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun recoveryUiRejectsAuthenticatedBackupFromAnotherShopBeforeReplacementConfirmation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val defaultDatabase = SqliteCounterPersistence.DATABASE_NAME
        val foreignDatabase = "ct051b-foreign-${java.util.UUID.randomUUID()}.db"
        val foreignNamespace = "ct051b-foreign-${java.util.UUID.randomUUID()}"
        context.deleteDatabase(defaultDatabase)
        context.deleteDatabase(foreignDatabase)

        val active = CounterModel(SqliteCounterPersistence(context))
        assertTrue(active.apply("ct051b-active-shop-order", ProposedCommand("create", null, "active shop chai", "chai", 1)).contains("Order #"))
        val activeOrderNumber = active.allOrders().single().number
        active.close()
        val foreign = CounterModel(SqliteCounterPersistence(context, foreignDatabase, foreignNamespace))
        assertTrue(foreign.apply("ct051b-foreign-shop-order", ProposedCommand("create", null, "foreign shop samosa", "samosa", 1)).contains("Order #"))
        foreign.close()

        val recoverySecret = "ct051b-foreign-shop-secret".toCharArray()
        val backup = java.io.ByteArrayOutputStream()
        PortableSnapshotBackup(context, foreignDatabase, foreignNamespace).export(backup, recoverySecret.copyOf())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "ct051b-foreign-${System.currentTimeMillis()}.ctbackup")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create synthetic foreign-shop SAF backup fixture.")
        var activity: MainActivity? = null
        try {
            context.contentResolver.openOutputStream(uri, "w")!!.use { it.write(backup.toByteArray()) }
            context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            val statusField = MainActivity::class.java.getDeclaredField("status").apply { isAccessible = true }
            var status: TextView? = null
            repeat(120) {
                instrumentation.runOnMainSync { status = runCatching { statusField.get(activity) as TextView }.getOrNull() }
                if (status != null) return@repeat
                Thread.sleep(100)
            }
            assertNotNull("Owner counter should be ready for backup identity preflight", status)
            val verifyMethod = MainActivity::class.java.getDeclaredMethod("verifyBackup", Uri::class.java, CharArray::class.java).apply { isAccessible = true }
            instrumentation.runOnMainSync { verifyMethod.invoke(activity, uri, recoverySecret) }
            var result = ""
            repeat(900) {
                instrumentation.runOnMainSync { result = status!!.text.toString() }
                if (result.startsWith("Backup verification failed") || result.startsWith("Backup verified")) return@repeat
                Thread.sleep(100)
            }
            assertTrue("A foreign authenticated shop must fail before the UI presents replacement confirmation: $result",
                result.startsWith("Backup verification failed") && result.contains("different or unverified shop identity"))
            val after = CounterModel(SqliteCounterPersistence(context))
            try {
                assertEquals(1, after.allOrders().size)
                val surviving = after.allOrders().single()
                assertEquals(activeOrderNumber, surviving.number)
                assertTrue("The active shop's order must remain intact", surviving.items.contains("Chai"))
            } finally { after.close() }
            var recoveryBusy = true
            instrumentation.runOnMainSync { recoveryBusy = MainActivity::class.java.getDeclaredField("recoveryBusy").apply { isAccessible = true }.getBoolean(activity) }
            assertFalse("Failed identity preflight should release the recovery busy state", recoveryBusy)
        } finally {
            recoverySecret.fill('\u0000')
            instrumentation.runOnMainSync { activity?.finish() }
            context.contentResolver.delete(uri, null, null)
            context.deleteDatabase(defaultDatabase)
            context.deleteDatabase(foreignDatabase)
            context.getSharedPreferences("chai_tapri_shop_identity_guard", Context.MODE_PRIVATE)
                .edit().remove("$foreignNamespace:$foreignDatabase").commit()
        }
    }

    @Test fun recoveryActivityCompletesBackupVerificationCallbackForSafContentUri() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        CounterModel(SqliteCounterPersistence(context)).close()
        val recoverySecret = "ct051b-ui-verification-secret".toCharArray()
        val backup = java.io.ByteArrayOutputStream()
        PortableSnapshotBackup(context).export(backup, recoverySecret.copyOf())
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, "ct051b-verification-${System.currentTimeMillis()}.ctbackup")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: error("Could not create synthetic SAF verification fixture.")
        try {
            context.contentResolver.openOutputStream(uri, "w")!!.use { it.write(backup.toByteArray()) }
            context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            val statusField = MainActivity::class.java.getDeclaredField("status").apply { isAccessible = true }
            var status: TextView? = null
            for (attempt in 0 until 120) {
                instrumentation.runOnMainSync { status = runCatching { statusField.get(activity) as TextView }.getOrNull() }
                if (status != null) break
                Thread.sleep(100)
            }
            assertTrue("Counter activity should finish loading before backup verification", status != null)
            val verifyMethod = MainActivity::class.java.getDeclaredMethod("verifyBackup", Uri::class.java, CharArray::class.java).apply { isAccessible = true }
            instrumentation.runOnMainSync { verifyMethod.invoke(activity, uri, recoverySecret) }
            var result = ""
            for (attempt in 0 until 900) {
                instrumentation.runOnMainSync { result = status!!.text.toString() }
                if (result.startsWith("Backup verified") || result.startsWith("Backup verification failed")) break
                Thread.sleep(100)
            }
            assertTrue("Recovery verification callback did not complete: $result", result.startsWith("Backup verified"))
            var busyAfterVerification = true
            instrumentation.runOnMainSync { busyAfterVerification = MainActivity::class.java.getDeclaredField("recoveryBusy").apply { isAccessible = true }.getBoolean(activity) }
            assertTrue("Successful verification releases the busy state before metadata confirmation", !busyAfterVerification)
            val model = CounterModel(SqliteCounterPersistence(context))
            assertTrue("Verifying a backup must not create or replace orders", model.allOrders().isEmpty())
            model.close()
            instrumentation.runOnMainSync { activity.finish() }
        } finally {
            recoverySecret.fill('\u0000')
            context.contentResolver.delete(uri, null, null)
            context.deleteDatabase("chai_tapri_counter.db")
        }
    }

    @Test fun ownerBackupMenuCreatesEncryptedSyntheticBackupThroughSafUi() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic Recovery Owner")
        val seed = CounterModel(SqliteCounterPersistence(context), setOf("saf_roundtrip_tea"), requireConfiguredProducts = true)
        assertTrue(seed.saveProduct(TapriProduct("saf_roundtrip_tea", "SAF Roundtrip Tea", "Chai", 1500, true, true, true)).startsWith("Product saved"))
        assertTrue(seed.saveProduct(TapriProduct("saf_roundtrip_samosa", "SAF Roundtrip Samosa", "Snacks", 2000, true, true, true)).startsWith("Product saved"))
        assertTrue(seed.saveCustomerProfile(CustomerProfile("saf_roundtrip_customer", "Synthetic SAF Customer")).contains("profile saved"))
        assertTrue(seed.confirmOpeningStock("saf_roundtrip_tea", 8, "synthetic SAF roundtrip opening count", "saf-roundtrip-stock").contains("8 units"))
        assertTrue(seed.confirmOpeningStock("saf_roundtrip_samosa", 8, "synthetic SAF roundtrip opening count", "saf-roundtrip-samosa-stock").contains("8 units"))
        assertTrue(seed.quickSaleSplit(listOf("saf_roundtrip_tea" to 2), 1000, "saf_roundtrip_customer", "saf-roundtrip-split-sale").startsWith("Quick sale"))
        val firstOrder = seed.allOrders().single()
        assertTrue(seed.repayCredit("saf_roundtrip_customer", 500, "saf-roundtrip-repayment").contains("Repayment"))
        assertTrue(seed.refundItems(firstOrder.number, mapOf("saf_roundtrip_tea" to 1), "sealed synthetic return", mapOf("saf_roundtrip_tea" to "restock"), true, "saf-roundtrip-partial-refund", firstOrder.revision).contains("Refund"))
        assertTrue(seed.quickSale(listOf("saf_roundtrip_samosa" to 1), "upi_pending", commandId = "saf-roundtrip-upi-order").startsWith("Quick sale"))
        seed.close()

        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val statusField = MainActivity::class.java.getDeclaredField("status").apply { isAccessible = true }
        val menuMethod = MainActivity::class.java.getDeclaredMethod("showRecoveryMenu").apply { isAccessible = true }
        try {
            var status: TextView? = null
            repeat(120) {
                instrumentation.runOnMainSync { status = runCatching { statusField.get(activity) as TextView }.getOrNull() }
                if (status != null) return@repeat
                Thread.sleep(100)
            }
            assertNotNull("Owner counter should load before starting its backup UI", status)

            val automation = instrumentation.uiAutomation
            fun findNode(textPrefix: String? = null, hintPrefix: String? = null, descriptionPrefix: String? = null, className: String? = null, exactText: Boolean = false): AccessibilityNodeInfo {
                repeat(160) {
                    var found: AccessibilityNodeInfo? = null
                    fun walk(node: AccessibilityNodeInfo) {
                        val text = node.text?.toString().orEmpty()
                        val hint = node.hintText?.toString().orEmpty()
                        val description = node.contentDescription?.toString().orEmpty()
                        if (found == null && ((className != null && node.className?.toString() == className) ||
                                (textPrefix != null && (if (exactText) text.equals(textPrefix, ignoreCase = true) else text.startsWith(textPrefix, ignoreCase = true))) ||
                                (hintPrefix != null && hint.startsWith(hintPrefix, ignoreCase = true)) ||
                                (descriptionPrefix != null && description.startsWith(descriptionPrefix, ignoreCase = true)))) found = node
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::walk)
                    }
                    automation.rootInActiveWindow?.let(::walk)
                    found?.let { return it }
                    Thread.sleep(100)
                }
                val visible = mutableListOf<String>()
                fun collect(node: AccessibilityNodeInfo) {
                    node.text?.toString()?.let(visible::add)
                    node.contentDescription?.toString()?.let(visible::add)
                    for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
                }
                automation.rootInActiveWindow?.let(::collect)
                throw AssertionError("SAF backup UI control not found: text=$textPrefix hint=$hintPrefix description=$descriptionPrefix; visible=${visible.joinToString(" | ")}")
            }
            val names = mutableListOf<String>()
            fun visibleNames(): List<String> {
                names.clear()
                fun collect(node: AccessibilityNodeInfo) {
                    node.text?.toString()?.let(names::add)
                    node.contentDescription?.toString()?.let(names::add)
                    for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
                }
                automation.rootInActiveWindow?.let(::collect)
                return names.toList()
            }
            fun clickText(text: String) {
                // Prefer an exact label so "Save" cannot accidentally activate the
                // DocumentsUI heading "Save to Downloads" through a clickable ancestor.
                val textNode = runCatching { findNode(textPrefix = text, exactText = true) }.getOrElse { findNode(textPrefix = text) }
                var target: AccessibilityNodeInfo? = textNode
                var clicked = false
                if (text.equals("Save", ignoreCase = true)) {
                    // DocumentsUI exposes its final SAVE action as a small text-backed
                    // control; a physical center tap avoids ACTION_CLICK succeeding on
                    // an accessibility wrapper without committing the document.
                    val bounds = android.graphics.Rect()
                    textNode.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty) {
                        clicked = textNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        val downTime = android.os.SystemClock.uptimeMillis()
                        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, bounds.exactCenterX(), bounds.exactCenterY(), 0)
                        try {
                            if (!clicked) {
                                automation.injectInputEvent(down, true)
                                Thread.sleep(80)
                                val upTime = android.os.SystemClock.uptimeMillis()
                                val up = MotionEvent.obtain(downTime, upTime, MotionEvent.ACTION_UP, bounds.exactCenterX(), bounds.exactCenterY(), 0)
                                try { clicked = automation.injectInputEvent(up, true) } finally { up.recycle() }
                            }
                        } finally {
                            down.recycle()
                        }
                        if (automation.rootInActiveWindow?.packageName?.toString() == "com.google.android.documentsui") {
                            automation.executeShellCommand("input tap ${bounds.exactCenterX().toInt()} ${bounds.exactCenterY().toInt()}").close()
                        }
                    }
                }
                while (target != null && !clicked) {
                    if (target.isClickable) clicked = target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    target = target.parent
                }
                if (!clicked) {
                    val bounds = android.graphics.Rect()
                    textNode.getBoundsInScreen(bounds)
                    if (!bounds.isEmpty) {
                        val x = bounds.exactCenterX()
                        val y = bounds.exactCenterY()
                        val downTime = android.os.SystemClock.uptimeMillis()
                        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
                        val up = MotionEvent.obtain(downTime, downTime + 80, MotionEvent.ACTION_UP, x, y, 0)
                        try {
                            automation.injectInputEvent(down, true)
                            clicked = automation.injectInputEvent(up, true)
                        } finally {
                            down.recycle()
                            up.recycle()
                        }
                    }
                }
                assertTrue("Could not click $text; picker text=${visibleNames().joinToString(" | ")}", clicked)
                if (text.equals("Save", ignoreCase = true)) {
                    var pickerStillActive = true
                    repeat(50) {
                        pickerStillActive = automation.rootInActiveWindow?.packageName?.toString() == "com.google.android.documentsui"
                        if (!pickerStillActive) return@repeat
                        Thread.sleep(100)
                    }
                    assertFalse("The SAF Save action must return to the app; visible=${visibleNames().joinToString(" | ")}", pickerStillActive)
                }
            }
            fun setText(hint: String, value: String) {
                val field = findNode(hintPrefix = hint)
                assertTrue("Could not enter $hint", field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }))
            }

            instrumentation.runOnMainSync { menuMethod.invoke(activity) }
            clickText("Create encrypted backup")
            val recoverySecret = "synthetic-saf-roundtrip-secret-2026"
            setText("Recovery secret (12+ characters)", recoverySecret)
            setText("Confirm recovery secret", recoverySecret)
            clickText("Continue")

            // The actual Android CreateDocument picker remains on screen here. SAF opens in
            // the last-used directory; require an explicit Downloads location before saving.
            var pickerText = ""
            val pickerDeadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < pickerDeadline) {
                pickerText = visibleNames().joinToString(" | ")
                if (pickerText.contains("Downloads", ignoreCase = true) && pickerText.contains("Save", ignoreCase = true)) break
                Thread.sleep(100)
            }
            assertTrue("CreateDocument must open in Downloads before export: $pickerText", pickerText.contains("Downloads", ignoreCase = true) && pickerText.contains("Save", ignoreCase = true))
            val filenameField = runCatching { findNode(hintPrefix = "File name") }.getOrNull()
                ?: runCatching { findNode(className = EditText::class.java.name) }.getOrNull()
            filenameField?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "cat051b-saf-roundtrip-${System.currentTimeMillis()}.ctbackup")
            })
            clickText("Save")

            var completion = ""
            val completionDeadline = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < completionDeadline) {
                instrumentation.runOnMainSync { completion = status?.text?.toString().orEmpty() }
                if (completion.startsWith("Encrypted backup created") || completion.startsWith("Backup failed")) break
                Thread.sleep(100)
            }
            assertTrue("The real SAF export flow should finish successfully; status=$completion", completion.startsWith("Encrypted backup created"))

            // Reopen the same artifact through Android's real OpenDocument picker and
            // complete the authenticated, explicit-replacement restore flow.
            instrumentation.runOnMainSync { menuMethod.invoke(activity) }
            clickText("Restore from backup")
            var restorePicker = ""
            val restorePickerDeadline = System.currentTimeMillis() + 15_000
            var backupRow = ""
            while (System.currentTimeMillis() < restorePickerDeadline) {
                val names = visibleNames()
                restorePicker = names.joinToString(" | ")
                backupRow = names.firstOrNull { it.startsWith("Preview the file ", ignoreCase = true) && it.endsWith(".ctbackup", ignoreCase = true) }.orEmpty()
                if (backupRow.isNotBlank() && restorePicker.contains("Downloads", ignoreCase = true)) break
                Thread.sleep(100)
            }
            assertTrue("OpenDocument should show the newly exported archive in Downloads: $restorePicker", backupRow.isNotBlank())
            val backupName = backupRow.removePrefix("Preview the file ")
            clickText(backupName)
            var pickerHasOpen = false
            val openButtonDeadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < openButtonDeadline) {
                pickerHasOpen = visibleNames().any { it.equals("Open", ignoreCase = true) }
                if (pickerHasOpen) break
                Thread.sleep(100)
            }
            if (pickerHasOpen) clickText("Open")
            setText("Recovery secret (12+ characters)", "incorrect-synthetic-secret-2026")
            clickText("Continue")
            var verificationText = ""
            val verificationDeadline = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < verificationDeadline) {
                verificationText = visibleNames().joinToString(" | ")
                if (verificationText.contains("Backup verified", ignoreCase = true) || verificationText.contains("Backup verification failed", ignoreCase = true)) break
                Thread.sleep(100)
            }
            assertTrue("An incorrect recovery secret must be rejected before replacement: $verificationText", verificationText.contains("Backup verification failed", ignoreCase = true))
            assertFalse("Incorrect recovery secret must not offer a verified replacement", verificationText.contains("Backup verified", ignoreCase = true))
            assertNull("Failed verification must release the global write barrier", BusinessWriteBarrier.currentMaintenance())
            val activeModelField = MainActivity::class.java.getDeclaredField("model").apply { isAccessible = true }
            val activeBeforeRetry = activeModelField.get(activity) as CounterModel
            assertEquals("Failed verification must preserve active orders", 2, activeBeforeRetry.allOrders().size)
            assertEquals("Failed verification must preserve active customer credit", 0, activeBeforeRetry.creditBalance("saf_roundtrip_customer"))
            assertEquals(7, activeBeforeRetry.stockLevels()["saf_roundtrip_tea"])

            // Verification failures discard the entered secret. Re-open the same
            // SAF document and prove the owner can retry with the correct secret.
            instrumentation.runOnMainSync { menuMethod.invoke(activity) }
            clickText("Restore from backup")
            var retryPicker = ""
            val retryPickerDeadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < retryPickerDeadline) {
                retryPicker = visibleNames().joinToString(" | ")
                if (retryPicker.contains(backupName, ignoreCase = true)) break
                Thread.sleep(100)
            }
            assertTrue("The same backup should remain selectable after failed verification: $retryPicker", retryPicker.contains(backupName, ignoreCase = true))
            clickText(backupName)
            pickerHasOpen = false
            val retryOpenDeadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < retryOpenDeadline) {
                pickerHasOpen = visibleNames().any { it.equals("Open", ignoreCase = true) }
                if (pickerHasOpen) break
                Thread.sleep(100)
            }
            if (pickerHasOpen) clickText("Open")
            setText("Recovery secret (12+ characters)", recoverySecret)
            clickText("Continue")
            verificationText = ""
            val correctSecretDeadline = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < correctSecretDeadline) {
                verificationText = visibleNames().joinToString(" | ")
                if (verificationText.contains("Backup verified", ignoreCase = true) || verificationText.contains("Backup verification failed", ignoreCase = true)) break
                Thread.sleep(100)
            }
            assertTrue("The exported archive must authenticate before replacement: $verificationText", verificationText.contains("Backup verified", ignoreCase = true))
            clickText("Continue")
            clickText("Replace and restore")
            var restoreActivityFinished = false
            var restoreFailure = ""
            val restoreDeadline = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < restoreDeadline) {
                instrumentation.runOnMainSync {
                    restoreActivityFinished = activity.isFinishing
                    restoreFailure = status?.text?.toString().orEmpty().takeIf { it.startsWith("Restore failed") }.orEmpty()
                }
                if (restoreActivityFinished || restoreFailure.isNotEmpty()) break
                Thread.sleep(100)
            }
            assertTrue("The real SAF restore should finish through the login handoff: $restoreFailure", restoreActivityFinished)
            val restoredStore = SqliteCounterPersistence(context)
            val restored = CounterModel(restoredStore, setOf("saf_roundtrip_tea"), requireConfiguredProducts = true)
            try {
                val restoredOrders = restored.allOrders()
                assertEquals("The backup should preserve both synthetic orders", 2, restoredOrders.size)
                val refundedOrder = restoredOrders.single { order -> order.lines.any { it.productId == "saf_roundtrip_tea" } }
                assertEquals(1500, refundedOrder.paidPaise)
                assertEquals(1500, refundedOrder.refundedPaise)
                assertEquals(1500, refundedOrder.creditReversedPaise)
                assertEquals(0, restored.creditBalance("saf_roundtrip_customer"))
                assertEquals(1, restored.creditRepayments().count { it.customerId == "saf_roundtrip_customer" && it.amountPaise == 500 })
                assertEquals(1, restored.paymentHistory().count { it.kind == "order_collection" && it.method == "cash" && it.amountPaise == 1000 })
                assertEquals(1, restored.paymentHistory().count { it.method == "upi" && it.status == "pending" })
                assertEquals(1, restored.paymentHistory().count { it.kind == "credit_reversal" && it.amountPaise == -1500 })
                assertEquals(7, restored.stockLevels()["saf_roundtrip_tea"])
                assertEquals(7, restored.stockLevels()["saf_roundtrip_samosa"])
                assertTrue(restored.stockMovements().any { it.reason == "sale_refund_restock" && it.productId == "saf_roundtrip_tea" })
                assertTrue(restored.auditEvents().any { it.contains("saf-roundtrip-partial-refund") })
                assertEquals("Duplicate command ignored.", restored.quickSaleSplit(listOf("saf_roundtrip_tea" to 2), 1000, "saf_roundtrip_customer", "saf-roundtrip-split-sale"))
                restoredStore.readableDatabase.use { db ->
                    fun count(table: String) = db.rawQuery("SELECT COUNT(*) FROM $table", null).use { it.moveToFirst(); it.getInt(0) }
                    assertEquals(count("command_receipts"), count("sync_outbox"))
                    assertEquals(restored.auditEvents().size, count("audit_events"))
                    assertEquals(restored.paymentHistory().size, count("payment_entries"))
                }
            } finally {
                restored.close()
            }
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.clear() }
        } finally {
            val uiAutomation = instrumentation.uiAutomation
            val activePackage = uiAutomation.rootInActiveWindow?.packageName?.toString().orEmpty()
            if (activePackage == "com.google.android.documentsui") {
                uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
                Thread.sleep(250)
            }
            instrumentation.runOnMainSync { if (!activity.isFinishing) activity.finish(); LocalSessionState.clear() }
        }
    }

    @Test fun cleanInstallRecoveryRestoresSyntheticBackupThroughSafUiWhenExplicitlyRequested() {
        val arguments = InstrumentationRegistry.getArguments()
        // This destructive drill is opt-in. The normal suite must not count an
        // assumption violation as a failure or accidentally replace local test data.
        if (arguments.getString("cat051bCleanRestore") != "true") {
            android.util.Log.i("CAT051B", "Clean-install restore drill not run; explicit synthetic recovery arguments are required.")
            return
        }
        val expectedBackupName = arguments.getString("cat051bBackupName")
            ?: throw AssertionError("Pass the exact synthetic backup filename for the clean-install recovery drill")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LocalSessionState.clear()
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(MainActivity.EXTRA_OPEN_RECOVERY, true)
        val activity = instrumentation.startActivitySync(intent)
        val automation = instrumentation.uiAutomation
        fun visibleNames(): List<String> {
            val result = mutableListOf<String>()
            fun collect(node: AccessibilityNodeInfo) {
                node.text?.toString()?.let(result::add)
                node.contentDescription?.toString()?.let(result::add)
                for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
            }
            automation.rootInActiveWindow?.let(::collect)
            return result
        }
        fun findNode(textPrefix: String? = null, hintPrefix: String? = null, descriptionPrefix: String? = null): AccessibilityNodeInfo {
            val deadline = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < deadline) {
                var found: AccessibilityNodeInfo? = null
                fun walk(node: AccessibilityNodeInfo) {
                    val text = node.text?.toString().orEmpty()
                    val hint = node.hintText?.toString().orEmpty()
                    val description = node.contentDescription?.toString().orEmpty()
                    if (found == null && ((textPrefix != null && text.startsWith(textPrefix, true)) ||
                                (hintPrefix != null && hint.startsWith(hintPrefix, true)) ||
                                (descriptionPrefix != null && description.startsWith(descriptionPrefix, true)))) found = node
                    for (index in 0 until node.childCount) node.getChild(index)?.let(::walk)
                }
                automation.rootInActiveWindow?.let(::walk)
                found?.let { return it }
                Thread.sleep(100)
            }
            throw AssertionError("Recovery UI control missing: text=$textPrefix hint=$hintPrefix description=$descriptionPrefix; visible=${visibleNames().joinToString(" | ")}")
        }
        fun clickText(text: String) {
            val node = findNode(textPrefix = text)
            var parent: AccessibilityNodeInfo? = node
            var clicked = false
            while (parent != null && !clicked) {
                if (parent.isClickable) clicked = parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                parent = parent.parent
            }
            if (!clicked) {
                val bounds = android.graphics.Rect()
                node.getBoundsInScreen(bounds)
                if (!bounds.isEmpty) {
                    val x = bounds.exactCenterX()
                    val y = bounds.exactCenterY()
                    val downTime = android.os.SystemClock.uptimeMillis()
                    val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, x, y, 0)
                    val up = MotionEvent.obtain(downTime, downTime + 80, MotionEvent.ACTION_UP, x, y, 0)
                    try {
                        automation.injectInputEvent(down, true)
                        clicked = automation.injectInputEvent(up, true)
                    } finally {
                        down.recycle()
                        up.recycle()
                    }
                }
            }
            assertTrue("Could not select $text; visible=${visibleNames().joinToString(" | ")}", clicked)
        }
        fun setText(hint: String, value: String) {
            val field = findNode(hintPrefix = hint)
            assertTrue("Could not enter $hint", field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }))
        }

        try {
            clickText("Restore from backup")
            var pickerLabels = emptyList<String>()
            val pickerDeadline = System.currentTimeMillis() + 20_000
            while (System.currentTimeMillis() < pickerDeadline) {
                pickerLabels = visibleNames()
                if (pickerLabels.any { it.equals("Preview the file $expectedBackupName", true) }) break
                Thread.sleep(100)
            }
            if (pickerLabels.none { it.equals("Preview the file $expectedBackupName", true) }) {
                runCatching { findNode(descriptionPrefix = "Show roots").performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                clickText("Downloads")
                pickerLabels = visibleNames()
            }
            val backupRow = pickerLabels.firstOrNull { it.equals("Preview the file $expectedBackupName", true) }
                ?: throw AssertionError("Expected synthetic backup not shown by SAF: ${pickerLabels.joinToString(" | ")}")
            val backupName = backupRow.removePrefix("Preview the file ")
            clickText(backupName)
            val openDeadline = System.currentTimeMillis() + 10_000
            while (System.currentTimeMillis() < openDeadline && visibleNames().none { it.equals("Open", true) }) Thread.sleep(100)
            if (visibleNames().any { it.equals("Open", true) }) clickText("Open")

            val recoverySecret = "synthetic-saf-roundtrip-secret-2026"
            setText("Recovery secret (12+ characters)", recoverySecret)
            clickText("Continue")
            var labels = emptyList<String>()
            val verifiedDeadline = System.currentTimeMillis() + 90_000
            while (System.currentTimeMillis() < verifiedDeadline) {
                labels = visibleNames()
                if (labels.any { it.equals("Backup verified", true) } || labels.any { it.contains("Backup verification failed", true) }) break
                Thread.sleep(100)
            }
            assertTrue("Clean-install restore must authenticate the archive before replacement: ${labels.joinToString(" | ")}", labels.any { it.equals("Backup verified", true) })
            clickText("Continue")
            clickText("Replace and restore")
            val finishedDeadline = System.currentTimeMillis() + 90_000
            var finished = false
            while (System.currentTimeMillis() < finishedDeadline) {
                instrumentation.runOnMainSync { finished = activity.isFinishing }
                if (finished) break
                Thread.sleep(100)
            }
            assertTrue("Restore should finish and hand off to local access", finished)

            val restoredStore = SqliteCounterPersistence(context)
            val restored = CounterModel(restoredStore, setOf("saf_roundtrip_tea"), requireConfiguredProducts = true)
            try {
                val orders = restored.allOrders()
                assertEquals("Clean-install restore must retain both orders", 2, orders.size)
                val teaOrder = orders.single { order -> order.lines.any { it.productId == "saf_roundtrip_tea" } }
                assertEquals(1500, teaOrder.paidPaise)
                assertEquals(1500, teaOrder.refundedPaise)
                assertEquals(1500, teaOrder.creditReversedPaise)
                assertTrue(orders.any { it.lines.any { line -> line.productId == "saf_roundtrip_samosa" } })
                assertEquals(0, restored.creditBalance("saf_roundtrip_customer"))
                assertEquals(1, restored.creditRepayments().count { it.customerId == "saf_roundtrip_customer" && it.amountPaise == 500 })
                assertEquals(1, restored.paymentHistory().count { it.kind == "order_collection" && it.method == "cash" && it.amountPaise == 1000 })
                assertEquals(1, restored.paymentHistory().count { it.method == "upi" && it.status == "pending" })
                assertEquals(1, restored.paymentHistory().count { it.kind == "credit_reversal" && it.amountPaise == -1500 })
                assertEquals(7, restored.stockLevels()["saf_roundtrip_tea"])
                assertEquals(7, restored.stockLevels()["saf_roundtrip_samosa"])
                assertTrue(restored.stockMovements().any { it.reason == "sale_refund_restock" && it.productId == "saf_roundtrip_tea" })
                assertTrue(restored.auditEvents().any { it.contains("saf-roundtrip-partial-refund") })
                restoredStore.readableDatabase.use { db ->
                    fun count(table: String) = db.rawQuery("SELECT COUNT(*) FROM $table", null).use { it.moveToFirst(); it.getInt(0) }
                    assertEquals(count("command_receipts"), count("sync_outbox"))
                    assertEquals(restored.auditEvents().size, count("audit_events"))
                    assertEquals(restored.paymentHistory().size, count("payment_entries"))
                }
                assertEquals("Duplicate command ignored.", restored.quickSaleSplit(listOf("saf_roundtrip_tea" to 2), 1000, "saf_roundtrip_customer", "saf-roundtrip-split-sale"))
                assertEquals("A replay after clean-install restore must not create another order", 2, restored.allOrders().size)
                val localKey = SecureDatabaseKeyManager(context, context.getDatabasePath(SqliteCounterPersistence.DATABASE_NAME)).getOrCreatePassphrase()
                assertTrue("Fresh install should have usable device-local database key material", localKey.isNotEmpty())
                localKey.fill(0)
            } finally {
                restored.close()
            }
        } finally {
            instrumentation.runOnMainSync { if (!activity.isFinishing) activity.finish(); LocalSessionState.clear() }
        }
    }

    @Test fun voiceSettingsPersistsLanguageAndAliasesWithoutExecutingBusinessCommands() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val setup = CounterModel(SqliteCounterPersistence(context))
        assertTrue(setup.saveProduct(TapriProduct("cutting_chai", "Cutting Chai", "Chai", 1000, true, true, true, listOf("cutting"))).startsWith("Product saved"))
        assertTrue(setup.saveVoiceLanguageTag("mr-IN").startsWith("Voice language saved"))
        setup.close()

        val activity = instrumentation.startActivitySync(Intent(context, VoiceSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun strings(): List<String> {
            val collected = mutableListOf<String>()
            instrumentation.runOnMainSync {
                fun collect(view: View) {
                    if (view is TextView) collected += view.text.toString()
                    if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
                }
                collect(activity.findViewById(android.R.id.content))
            }
            return collected
        }
        repeat(30) { if (strings().any { it == "Save aliases" }) return@repeat; Thread.sleep(100) }
        assertTrue(strings().contains("Voice Settings · CT-31"))
        assertTrue(strings().any { it.contains("continuous Bluetooth listening is not implemented") })
        val widgets = mutableListOf<android.view.View>()
        instrumentation.runOnMainSync {
            fun collect(view: View) {
                if (view is Spinner || view is EditText || view is Button) widgets += view
                if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
            }
            collect(activity.findViewById(android.R.id.content))
        }
        val spinners = widgets.filterIsInstance<Spinner>()
        val aliasEditor = widgets.filterIsInstance<EditText>().single()
        assertEquals(2, spinners.size)
        assertEquals(1, spinners[0].selectedItemPosition)
        instrumentation.runOnMainSync {
            val cuttingChaiPosition = (0 until spinners[1].count).single { spinners[1].getItemAtPosition(it).toString().contains("(cutting_chai)") }
            spinners[1].setSelection(cuttingChaiPosition)
            aliasEditor.setText("cutting\ncut chai")
            widgets.filterIsInstance<Button>().single { it.text.toString() == "Save aliases" }.performClick()
        }
        repeat(30) { if (strings().any { it.startsWith("Product saved") }) return@repeat; Thread.sleep(100) }
        assertTrue(strings().any { it.startsWith("Product saved") })
        instrumentation.runOnMainSync {
            spinners[0].setSelection(2)
            widgets.filterIsInstance<Button>().single { it.text.toString() == "Save language" }.performClick()
        }
        repeat(30) { if (strings().any { it.startsWith("Voice language saved") }) return@repeat; Thread.sleep(100) }
        assertTrue(strings().any { it.startsWith("Voice language saved") })

        val verify = CounterModel(SqliteCounterPersistence(context))
        assertEquals("en-IN", verify.voiceLanguageTag())
        assertEquals(listOf("cutting", "cut chai"), verify.products().single { it.productId == "cutting_chai" }.aliases)
        assertTrue(verify.auditEvents().any { it.contains("voice.language_updated language=en-IN") })
        assertTrue(verify.allOrders().isEmpty())
        verify.close()
        instrumentation.runOnMainSync { activity.finish() }
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun shopProfileSettingsEditPersistsOwnerChangesWithoutFinancialSideEffects() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic test owner")
        CounterModel(SqliteCounterPersistence(context)).use { model ->
            assertTrue(model.saveShopProfile(ShopProfile("Old Tea Corner", "chai_tapri", "hi-IN", "INR")).startsWith("Shop setup saved"))
        }

        val activity = instrumentation.startActivitySync(Intent(context, ShopSetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun widgets(): List<View> {
            val found = mutableListOf<View>()
            instrumentation.runOnMainSync {
                fun visit(view: View) {
                    if (view is EditText || view is Spinner || view is Button || view is TextView) found += view
                    if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
                }
                visit(activity.findViewById(android.R.id.content))
            }
            return found
        }
        repeat(60) { if (widgets().filterIsInstance<Button>().any { it.text.toString() == "Save shop profile" }) return@repeat; Thread.sleep(100) }
        val initial = widgets()
        assertTrue(initial.filterIsInstance<TextView>().any { it.text.toString().contains("Shop Profile & Settings · CT-32") })
        val name = initial.filterIsInstance<EditText>().single()
        val selectors = initial.filterIsInstance<Spinner>()
        assertEquals(2, selectors.size)
        instrumentation.runOnMainSync {
            name.setText("Updated Tea Corner")
            selectors[0].setSelection(3)
            selectors[1].setSelection(2)
            initial.filterIsInstance<Button>().single { it.text.toString() == "Save shop profile" }.performClick()
        }
        var saved = false
        repeat(60) {
            saved = widgets().filterIsInstance<TextView>().any { it.text.toString().startsWith("Shop setup saved") }
            if (!saved) Thread.sleep(100)
        }
        assertTrue("Owner profile save should finish with success feedback", saved)
        CounterModel(SqliteCounterPersistence(context)).use { model ->
            assertEquals(ShopProfile("Updated Tea Corner", "cafe", "en-IN", "INR"), model.shopProfile())
            assertTrue(model.auditRecords().any { it.event.contains("shop.profile_updated") })
            assertTrue("Editing shop configuration must not create an order", model.allOrders().isEmpty())
            assertTrue("Editing shop configuration must not create payments", model.paymentHistory().isEmpty())
            assertTrue("Editing shop configuration must not create stock movements", model.stockMovements().isEmpty())
        }
        instrumentation.runOnMainSync { activity.finish() }
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun newShopSetupSavesProfileAndContinuesToProductCatalogue() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic onboarding owner")
        val setup = instrumentation.startActivitySync(
            Intent(context, ShopSetupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        val catalogueMonitor = instrumentation.addMonitor(ProductCatalogueActivity::class.java.name, null, false)
        var catalogue: ProductCatalogueActivity? = null
        try {
            fun find(textPrefix: String? = null, hint: String? = null): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
                fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    val text = node.text?.toString().orEmpty()
                    if ((textPrefix != null && text.startsWith(textPrefix, ignoreCase = true)) ||
                        (hint != null && node.hintText?.toString() == hint)) return node
                    for (index in 0 until node.childCount) node.getChild(index)?.let { visit(it)?.let { found -> return found } }
                    return null
                }
                return visit(root)
            }
            fun await(textPrefix: String? = null, hint: String? = null): AccessibilityNodeInfo {
                repeat(100) { find(textPrefix, hint)?.let { return it }; Thread.sleep(100) }
                throw AssertionError("Shop setup control not found: text=$textPrefix hint=$hint")
            }
            fun tap(text: String) {
                assertTrue("Could not activate $text", await(textPrefix = text).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            fun set(hint: String, value: String) {
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
                assertTrue("Could not enter $hint", await(hint = hint).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            }

            await(textPrefix = "Shop Setup")
            set("For example, Shree Tea Corner", "First Tapri")
            tap("Save and configure products")
            catalogue = catalogueMonitor.waitForActivityWithTimeout(15_000) as? ProductCatalogueActivity
            assertNotNull("Product catalogue activity should be resumed", catalogue)
            var catalogueReady = false
            repeat(100) {
                instrumentation.runOnMainSync {
                    fun hasAddProduct(view: View): Boolean =
                        (view is Button && view.text.toString().startsWith("Add product", true)) ||
                            (view is ViewGroup && (0 until view.childCount).any { index -> hasAddProduct(view.getChildAt(index)) })
                    catalogueReady = catalogue?.window?.decorView?.let(::hasAddProduct) == true
                }
                if (catalogueReady) return@repeat
                Thread.sleep(100)
            }
            assertTrue("Successful shop setup should open the real product catalogue", catalogueReady)
            CounterModel(SqliteCounterPersistence(context)).use { model ->
                assertEquals("First Tapri", model.shopProfile().shopName)
                assertTrue("Guided setup must not fabricate orders", model.allOrders().isEmpty())
                assertTrue("Guided setup must not fabricate payments", model.paymentHistory().isEmpty())
                assertTrue("Guided setup must not fabricate stock movements", model.stockMovements().isEmpty())
            }
        } finally {
            instrumentation.removeMonitor(catalogueMonitor)
            instrumentation.runOnMainSync { catalogue?.finish(); setup.finish() }
            Thread.sleep(300)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun ownerCanCompleteGuidedSetupAndRecordFirstSaleFromShopHome() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("First Sale Owner")
        val setupMonitor = instrumentation.addMonitor(ShopSetupActivity::class.java.name, null, false)
        val catalogueMonitor = instrumentation.addMonitor(ProductCatalogueActivity::class.java.name, null, false)
        val stockMonitor = instrumentation.addMonitor(StockCountActivity::class.java.name, null, false)
        val saleMonitor = instrumentation.addMonitor(QuickSaleActivity::class.java.name, null, false)
        var home: ShopHomeActivity? = null
        var setup: ShopSetupActivity? = null
        var catalogue: ProductCatalogueActivity? = null
        var stock: StockCountActivity? = null
        var sale: QuickSaleActivity? = null
        try {
            runCatching { instrumentation.uiAutomation.executeShellCommand("cmd statusbar collapse").close() }
            Thread.sleep(500)
            fun find(text: String? = null, hint: String? = null): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
                fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    if ((text != null && node.text?.toString()?.startsWith(text, ignoreCase = true) == true) ||
                        (hint != null && node.hintText?.toString() == hint)) return node
                    for (index in 0 until node.childCount) node.getChild(index)?.let { walk(it)?.let { found -> return found } }
                    return null
                }
                return walk(root)
            }
            fun await(text: String? = null, hint: String? = null): AccessibilityNodeInfo {
                repeat(150) { find(text, hint)?.let { return it }; Thread.sleep(100) }
                val labels = mutableListOf<String>()
                fun collect(node: AccessibilityNodeInfo?) {
                    if (node == null) return
                    node.text?.toString()?.takeIf(String::isNotBlank)?.let(labels::add)
                    for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
                }
                collect(instrumentation.uiAutomation.rootInActiveWindow)
                throw AssertionError("First-sale workflow control not found: text=$text hint=$hint; UI=${labels.joinToString(" | ")}")
            }
            fun tap(text: String) {
                val node = await(text = text)
                assertTrue("Could not activate $text", node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            fun set(hint: String, value: String) {
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
                assertTrue("Could not enter $hint", await(hint = hint).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            }

            home = instrumentation.startActivitySync(Intent(context, ShopHomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as? ShopHomeActivity
            assertNotNull("Shop Home should open for an authenticated owner", home)
            tap("Continue setup · shop identity")
            setup = setupMonitor.waitForActivityWithTimeout(15_000) as? ShopSetupActivity
            assertNotNull("Home should route the owner to shop identity setup", setup)
            set("For example, Shree Tea Corner", "First Sale Tapri")
            tap("Save and configure products")
            catalogue = catalogueMonitor.waitForActivityWithTimeout(15_000) as? ProductCatalogueActivity
            assertNotNull("A saved shop profile should open the catalogue", catalogue)

            tap("Add product")
            set("Stable product ID, e.g. bun_maska", "first_sale_cutting_chai")
            set("Product name", "First Sale Cutting Chai")
            set("Category", "Chai")
            set("Actual selling price in ₹", "15.00")
            tap("I confirm this is the shop's actual price")
            tap("Save")
            val productTitle = await(text = "First Sale Cutting Chai · Chai")
            var productCard: AccessibilityNodeInfo? = productTitle.parent
            var countAction: AccessibilityNodeInfo? = null
            repeat(6) {
                val parent = productCard ?: return@repeat
                if (countAction != null) return@repeat
                fun search(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    if (node.text?.toString()?.startsWith("Confirm physical opening stock", true) == true) return node
                    for (index in 0 until node.childCount) node.getChild(index)?.let { search(it)?.let { found -> return found } }
                    return null
                }
                countAction = search(parent)
                if (countAction == null) productCard = parent.parent
            }
            assertNotNull("New product card should offer an actual opening count", countAction)
            assertTrue(countAction!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            set("Physical quantity counted (0 to 100000)", "8")
            set("Count note / reason (at least 4 characters)", "synthetic first stock count")
            tap("Save physical count")
            repeat(100) {
                val ready = SqliteCounterPersistence(context).use { store ->
                    val state = store.load()
                    state?.stockConfirmedProductIds?.contains("first_sale_cutting_chai") == true &&
                        state.stock["first_sale_cutting_chai"] == 8
                }
                if (ready) return@repeat
                Thread.sleep(100)
            }

            instrumentation.runOnMainSync { catalogue?.finish(); setup?.finish() }
            assertNotNull("Home should reopen after setup", home)
            val bullet = 0x00b7.toChar()
            assertTrue("Completed setup should be explicit", await(text = "Setup complete ${bullet} your confirmed catalogue and stock are ready for sales.").text != null)
            tap("Quick Sale ${bullet} CT-06")
            sale = saleMonitor.waitForActivityWithTimeout(15_000) as? QuickSaleActivity
            assertNotNull("A ready setup should open the native Quick Sale screen", sale)
            val search = await(hint = "Search product, category or alias")
            val query = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "First Sale Cutting Chai") }
            assertTrue(search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, query))
            tap("FIRST SALE CUTTING CHAI · ₹15.00")
            await(text = "1 units × First Sale Cutting Chai")
            tap("Checkout")
            tap("Cash received")

            var saved: CounterSnapshot? = null
            repeat(100) {
                val current = SqliteCounterPersistence(context).use { it.load() }
                if (current?.orders?.any { order -> order.lines.any { it.productId == "first_sale_cutting_chai" } } == true) saved = current
                if (saved != null) return@repeat
                Thread.sleep(100)
            }
            assertNotNull("First sale should persist after guided onboarding", saved)
            val state = saved!!
            val firstOrder = state.orders.single { it.lines.any { line -> line.productId == "first_sale_cutting_chai" } }
            assertEquals(1500, firstOrder.lines.sumOf { it.quantity * it.unitPricePaise })
            assertEquals(Payment.STAFF_DECLARED, firstOrder.payment)
            assertEquals(7, state.stock.getValue("first_sale_cutting_chai"))
            assertEquals("staff_declared", state.paymentEntries.single { it.orderNumber == firstOrder.number && it.method == "cash" }.status)
            assertEquals(1, state.stockMovements.count { it.productId == "first_sale_cutting_chai" && it.orderNumber == firstOrder.number && it.reason == "quick_sale" })
            assertTrue(state.auditEvents.any { it.contains("first_sale_cutting_chai") })
        } finally {
            listOf(setupMonitor, catalogueMonitor, stockMonitor, saleMonitor).forEach(instrumentation::removeMonitor)
            instrumentation.runOnMainSync { sale?.finish(); stock?.finish(); catalogue?.finish(); setup?.finish(); home?.finish(); LocalSessionState.clear() }
            Thread.sleep(300)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun businessAlertsSummarizeSyncConflictAndWaitingEventsAndRouteOwnerToCloudSync() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("tea_pack", "Tea Pack", "Pantry", 500, true, false, true, reorderThreshold = 3)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("tea_pack", 2, "synthetic low-stock alert", "alerts-stock-count").contains("2 units"))
        model.close()
        var conflictedEventId = ""
        val firstQueued = SqliteCounterPersistence(context).use { persistence ->
            persistence.loadPendingSyncEvents(1).single().also { queued ->
                conflictedEventId = queued.eventId
                assertTrue("The first queued event should record a server conflict", persistence.recordSyncOutcome(queued.eventId, "conflict", 1L))
            }
            persistence.loadSyncOutboxSummary()
        }
        assertTrue("A conflict must be visible as an aggregate, not as an event payload", firstQueued.conflicts == 1)
        assertTrue(firstQueued.pending > 0)
        SyncBackgroundStatus.record(context, "conflict")
        LocalSessionState.establish("Synthetic Owner")
        val activity = instrumentation.startActivitySync(Intent(context, BusinessAlertsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val monitor = instrumentation.addMonitor(CloudSyncActivity::class.java.name, null, false)
        val strings = mutableListOf<String>()
        repeat(30) {
            strings.clear()
            instrumentation.runOnMainSync {
                fun collect(view: View) {
                    if (view is TextView) strings += view.text.toString()
                    if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
                }
                collect(activity.findViewById(android.R.id.content))
            }
            if (strings.any { it.contains("Only the owner can open Cloud Sync") }) return@repeat
            Thread.sleep(100)
        }
        assertTrue(strings.any { it == "Business Alerts · CT-30" })
        assertTrue(strings.any { it.contains("Low stock") && it.contains("Tea Pack") })
        assertTrue(strings.any { it.contains("2 units on hand") && it.contains("alert threshold 3 units") })
        assertTrue(strings.any { it.contains("Low-stock alerts use only owner-configured thresholds") })
        assertTrue("Conflict alert should render; actual text=$strings", strings.any { it.contains("Sync paused at a conflict") } && strings.any { it.contains("1 local event") })
        assertTrue("Pending alert should render; actual text=$strings", strings.any { it.contains("Records are waiting to sync") })
        assertTrue("Preservation disclaimer should render; actual text=$strings", strings.any { it.contains("Local business records remain on this device") })
        assertTrue("Owner sync action should render; actual text=$strings", strings.any { it == "Review Cloud Sync" })
        assertFalse("Event IDs must not appear in alerts", strings.any { it.contains(conflictedEventId) })
        try {
            var action: Button? = null
            instrumentation.runOnMainSync {
                fun visit(view: View) {
                    if (view is Button && view.text.toString() == "Review Cloud Sync") action = view
                    if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
                }
                visit(activity.findViewById(android.R.id.content))
            }
            assertNotNull("Owner should have a direct Cloud Sync action", action)
            instrumentation.runOnMainSync { requireNotNull(action).performClick() }
            val cloudSync = instrumentation.waitForMonitorWithTimeout(monitor, 5_000)
            assertNotNull("Owner action should open the existing Cloud Sync screen", cloudSync)
            instrumentation.runOnMainSync { cloudSync?.finish(); activity.finish() }
        } finally {
            instrumentation.removeMonitor(monitor)
            LocalSessionState.clear()
            SyncBackgroundStatus.record(context, "idle")
            context.deleteDatabase("chai_tapri_counter.db")
        }
    }

    @Test fun businessAlertNotificationIsPermissionGatedAndContainsNoBusinessDetails() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        manager.cancel(BusinessAlertNotification.NOTIFICATION_ID)
        assertEquals(BusinessAlertNotification.Result.NO_ALERTS, BusinessAlertNotification.postCurrentSummary(context, 0))
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("notification_tea", "Synthetic Tea Product", "Chai", 1500, true, false, true, reorderThreshold = 3)).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("notification_tea", 1, "synthetic notification test", "notification-test-stock").startsWith("Opening stock confirmed"))
        }
        LocalSessionState.establish("Synthetic Notification Owner")
        val activity = instrumentation.startActivitySync(Intent(context, BusinessAlertsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            var action: Button? = null
            var periodicOptIn: Button? = null
            repeat(50) {
                instrumentation.runOnMainSync {
                    fun visit(view: View) {
                        if (view is Button && view.text.toString() == "Send private reminder notification") action = view
                        if (view is Button && view.text.toString() in setOf("Enable periodic private reminders", "Disable periodic private reminders")) periodicOptIn = view
                        if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
                    }
                    visit(activity.findViewById(android.R.id.content))
                }
                if (action == null || periodicOptIn == null) Thread.sleep(100)
            }
            assertNotNull("A current low-stock alert should offer an explicit notification action", action)
            assertNotNull("Business Alerts should expose an explicit periodic reminder opt-in", periodicOptIn)
            instrumentation.runOnMainSync { requireNotNull(action).performClick() }
            val notificationsAllowed = android.os.Build.VERSION.SDK_INT < 33 ||
                androidx.core.content.ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!notificationsAllowed || !androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                Thread.sleep(250)
                assertTrue(manager.activeNotifications.none { it.id == BusinessAlertNotification.NOTIFICATION_ID })
            } else {
                val posted = manager.activeNotifications.single { it.id == BusinessAlertNotification.NOTIFICATION_ID }.notification
                assertEquals("Shop reminders need review", posted.extras.getString(android.app.Notification.EXTRA_TITLE))
                val body = posted.extras.getString(android.app.Notification.EXTRA_TEXT).orEmpty()
                assertTrue(body.contains("current business alerts"))
                assertFalse(body.contains("₹"))
                assertFalse(body.contains("Synthetic Tea Product"))
                assertEquals(BusinessAlertNotification.CHANNEL_ID, posted.channelId)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            manager.cancel(BusinessAlertNotification.NOTIFICATION_ID)
            LocalSessionState.clear()
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun lowStockAlertReviewOpensInventoryWithoutChangingLedger() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("ct30_route_tea", "Route Test Tea", "Chai", 1000, true, false, true, reorderThreshold = 4)).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("ct30_route_tea", 2, "synthetic low-stock route", "ct30-route-stock").startsWith("Opening stock confirmed"))
        }
        val before = SqliteCounterPersistence(context).use { it.load() ?: error("Synthetic alert ledger missing") }
        val monitor = instrumentation.addMonitor(InventoryOverviewActivity::class.java.name, null, false)
        val alerts = instrumentation.startActivitySync(Intent(context, BusinessAlertsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var inventory: Activity? = null
        try {
            var reviewButton: Button? = null
            repeat(50) {
                instrumentation.runOnMainSync {
                    fun visit(view: View) {
                        if (view is Button && view.text.toString() == "Review inventory") reviewButton = view
                        if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
                    }
                    visit(alerts.findViewById(android.R.id.content))
                }
                if (reviewButton == null) Thread.sleep(100)
            }
            assertNotNull("Low-stock alert should provide a direct inventory review action", reviewButton)
            instrumentation.runOnMainSync { requireNotNull(reviewButton).performClick() }
            inventory = instrumentation.waitForMonitorWithTimeout(monitor, 5_000)
            assertNotNull("Review inventory should open CT-15", inventory)
            val after = SqliteCounterPersistence(context).use { it.load() ?: error("Alert navigation removed the ledger") }
            assertEquals("Alert navigation is read-only", before, after)
        } finally {
            instrumentation.removeMonitor(monitor)
            instrumentation.runOnMainSync { inventory?.finish(); alerts.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun businessAlertRoutesOpenOrdersPaymentsAndCreditWithoutChangingLedger() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("ct30_route_tea", "Route Tea", "Chai", 1000, true, true, true, reorderThreshold = 10)).startsWith("Product saved"))
            assertTrue(model.saveProduct(TapriProduct("ct30_route_coffee", "Route Coffee", "Coffee", 1500, true, false, true)).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("ct30_route_tea", 10, "synthetic alert routes", "ct30-route-tea-stock").startsWith("Opening stock confirmed"))
            assertTrue(model.confirmOpeningStock("ct30_route_coffee", 10, "synthetic alert routes", "ct30-route-coffee-stock").startsWith("Opening stock confirmed"))
            assertTrue(model.quickSale(listOf("ct30_route_tea" to 1), "upi_pending", commandId = "ct30-route-upi-sale").startsWith("Quick sale"))
            assertTrue(model.saveCustomerProfile(CustomerProfile("ct30-credit-customer", "Route Customer")).startsWith("Customer profile saved"))
            assertTrue(model.quickSale(listOf("ct30_route_coffee" to 1), "udhar", "ct30-credit-customer", "ct30-route-credit-sale").startsWith("Quick sale"))
            assertTrue(model.apply("ct30-route-open-order", ProposedCommand("create", null, "synthetic open order", "ct30_route_tea", 1)).contains("Order #"))
            assertTrue(model.saveSupplier("ct30_route_dealer", "Route Dealer", "ct30-route-supplier").startsWith("Supplier saved"))
            assertTrue(model.receivePurchase("ct30_route_dealer", mapOf("ct30_route_coffee" to 1), mapOf("ct30_route_coffee" to 500), "ct30-route-receipt").startsWith("Received"))
            assertTrue(model.openCashDrawer(5_000, "ct30-route-drawer-close-open").startsWith("Cash drawer opened"))
            assertTrue(model.closeCashDrawer(6_000, "ct30-route-drawer-close").contains("unresolved variance"))
            assertTrue(model.openCashDrawer(5_000, "ct30-route-active-drawer").startsWith("Cash drawer opened"))
        }
        val before = SqliteCounterPersistence(context).use { it.load() ?: error("Synthetic alert ledger missing") }
        val routes = listOf(
            "Review live orders" to LiveOrdersActivity::class.java,
            "Review payments" to PaymentActivity::class.java,
            "Review customer credit" to CustomerCreditActivity::class.java,
            "Review inventory" to InventoryOverviewActivity::class.java,
            "Review purchases" to ProcurementActivity::class.java,
            "Review shift" to StaffShiftsActivity::class.java,
            "Review daily closing" to DailyClosingActivity::class.java
        )
        LocalSessionState.establish("Synthetic Owner")
        try {
            routes.forEach { (label, destination) ->
                val monitor = instrumentation.addMonitor(destination.name, null, false)
                val alerts = instrumentation.startActivitySync(Intent(context, BusinessAlertsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                var action: Button? = null
                try {
                    repeat(50) {
                        instrumentation.runOnMainSync {
                            fun visit(view: View) {
                                if (view is Button && view.text.toString() == label) action = view
                                if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
                            }
                            visit(alerts.findViewById(android.R.id.content))
                        }
                        if (action == null) Thread.sleep(100)
                    }
                    assertNotNull("Expected $label action for a synthetic alert", action)
                    instrumentation.runOnMainSync { requireNotNull(action).performClick() }
                    val target = instrumentation.waitForMonitorWithTimeout(monitor, 5_000)
                    assertNotNull("$label should open ${destination.simpleName}", target)
                    instrumentation.runOnMainSync { target?.finish(); alerts.finish() }
                    val after = SqliteCounterPersistence(context).use { it.load() ?: error("Alert navigation removed the ledger") }
                    assertEquals("$label is read-only", before, after)
                } finally {
                    instrumentation.removeMonitor(monitor)
                    instrumentation.runOnMainSync { alerts.finish() }
                }
            }
        } finally {
            LocalSessionState.clear()
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun dailyReportRendersSelectedLocalDateLedgerTotalsAndDisclaimsProfit() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context))
        assertTrue(model.saveProduct(TapriProduct("chai", "Regular Chai", "Chai", 1500, true, true, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("chai", 10, "synthetic report fixture", "report-opening-stock").startsWith("Opening stock confirmed"))
        assertTrue(model.quickSale(listOf("chai" to 1), "cash", commandId = "report-synthetic-sale").startsWith("Quick sale"))
        assertTrue(model.recordExpense("supplies", 500, "cash", "synthetic report expense", "report-synthetic-expense").startsWith("Expense recorded"))
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, DailyReportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val strings = mutableListOf<String>()
        repeat(20) {
            strings.clear()
            instrumentation.runOnMainSync {
                fun collect(view: View) {
                    if (view is TextView) strings += view.text.toString()
                    if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
                }
                collect(activity.findViewById(android.R.id.content))
            }
            if (strings.any { it.contains("Profit is unavailable") }) return@repeat
            Thread.sleep(100)
        }
        assertTrue(strings.any { it.contains("Selected business date:") })
        assertTrue(strings.any { it.contains("Recorded sales, net of current refunds on these orders") })
        assertTrue(strings.any { it == "₹15.00" })
        assertTrue(strings.any { it == "₹5.00" })
        assertTrue(strings.any { it.contains("Profit is unavailable") })
        assertTrue(strings.any { it == "Export current report as CSV" })
        instrumentation.runOnMainSync { activity.finish() }
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun dailyReportDatePickerSelectsPreviousLocalDayWithoutChangingLedger() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("ct29_date_tea", "Date Test Tea", "Chai", 1500, true, true, true)).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("ct29_date_tea", 4, "synthetic date-picker fixture", "ct29-date-stock").startsWith("Opening stock confirmed"))
            assertTrue(model.quickSale(listOf("ct29_date_tea" to 1), "cash", commandId = "ct29-date-sale").startsWith("Quick sale"))
        }
        val before = SqliteCounterPersistence(context).use { it.load() ?: error("Seeded synthetic report ledger missing") }
        val zone = java.time.ZoneId.systemDefault()
        val activity = instrumentation.startActivitySync(Intent(context, DailyReportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            var initialScreenTexts = emptyList<String>()
            val selectedDatePattern = Regex("\\d{4}-\\d{2}-\\d{2}")
            repeat(300) {
                val screenTexts = mutableListOf<String>()
                instrumentation.runOnMainSync {
                    fun collect(view: View) {
                        if (view is TextView) screenTexts += view.text.toString()
                        if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
                    }
                    collect(activity.findViewById(android.R.id.content))
                }
                initialScreenTexts = screenTexts.toList()
                if (screenTexts.any { it.startsWith("Selected business date:") }) return@repeat
                Thread.sleep(100)
            }
            val appTodayText = initialScreenTexts.firstOrNull { it.startsWith("Selected business date:") }
                ?: error("Daily report did not render its initial business date: ${initialScreenTexts.distinct().take(30).joinToString(" | ")}")
            val today = java.time.LocalDate.parse(selectedDatePattern.find(appTodayText)?.value
                ?: error("Could not parse business date from app: $appTodayText"))
            val previousDay = today.minusDays(1)
            fun findNode(predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
                fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if (node == null) return null
                    if (predicate(node)) return node
                    for (index in 0 until node.childCount) visit(node.getChild(index))?.let { return it }
                    return null
                }
                return visit(root)
            }
            fun awaitNode(predicate: (AccessibilityNodeInfo) -> Boolean, description: String): AccessibilityNodeInfo {
                repeat(300) {
                    findNode(predicate)?.let { return it }
                    Thread.sleep(100)
                }
                val visible = mutableListOf<String>()
                fun collect(node: AccessibilityNodeInfo?) {
                    if (node == null) return
                    node.text?.toString()?.takeIf(String::isNotBlank)?.let(visible::add)
                    node.contentDescription?.toString()?.takeIf(String::isNotBlank)?.let(visible::add)
                    for (index in 0 until node.childCount) collect(node.getChild(index))
                }
                val root = instrumentation.uiAutomation.rootInActiveWindow
                collect(root)
                throw AssertionError("CT-29 date picker node not found: $description; activePackage=${root?.packageName}; visible=${visible.distinct().take(160).joinToString(" | ")}")
            }
            fun click(node: AccessibilityNodeInfo, label: String) {
                assertTrue("Could not click CT-29 $label", node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }

            click(awaitNode({ it.text?.toString()?.equals("Choose report date", ignoreCase = true) == true }, "Choose report date"), "date selector")
            if (previousDay.month != today.month || previousDay.year != today.year) {
                click(awaitNode({ (it.contentDescription?.toString() ?: it.text?.toString()).orEmpty().contains("Previous month", ignoreCase = true) }, "previous month"), "previous month")
            }
            val fullDate = java.text.DateFormat.getDateInstance(java.text.DateFormat.FULL, java.util.Locale.getDefault())
                .format(java.util.Date.from(previousDay.atStartOfDay(zone).toInstant()))
            val targetCalendarDate = previousDay.format(java.time.format.DateTimeFormatter.ofPattern("dd MMMM yyyy", java.util.Locale.getDefault()))
            val dayNode = awaitNode({ node ->
                val description = node.contentDescription?.toString().orEmpty()
                val text = node.text?.toString().orEmpty()
                description.contains(targetCalendarDate, ignoreCase = true) || text.contains(targetCalendarDate, ignoreCase = true)
            }, "calendar day $fullDate")
            click(dayNode, "previous business date")
            click(awaitNode({ it.text?.toString().equals("OK", ignoreCase = true) }, "date picker OK"), "confirm date")

            var selectedDateIsRendered = false
            var lastScreenTexts = emptyList<String>()
            for (attempt in 0 until 300) {
                val screenTexts = mutableListOf<String>()
                instrumentation.runOnMainSync {
                    fun collect(view: View) {
                        if (view is TextView) screenTexts += view.text.toString()
                        if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
                    }
                    collect(activity.findViewById(android.R.id.content))
                }
                lastScreenTexts = screenTexts.toList()
                selectedDateIsRendered = screenTexts.any { it.contains("Selected business date:") && it.contains(previousDay.toString()) } ||
                    screenTexts.any { it == "Activity for $previousDay" }
                if (selectedDateIsRendered) break
                Thread.sleep(100)
            }
            assertTrue("Report should display the selected previous local date $previousDay; visible=${lastScreenTexts.distinct().take(30).joinToString(" | ")}", selectedDateIsRendered)
            val after = SqliteCounterPersistence(context).use { it.load() ?: error("Report date selection removed the ledger") }
            assertEquals("Browsing a report date must be read-only", before, after)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun dailyReportExportsNonzeroSyntheticLedgerThroughSafSaveDialog() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("ct29_export_tea", "Export Tea", "Chai", 1500, true, true, true)).startsWith("Product saved"))
            assertTrue(model.saveProduct(TapriProduct("ct29_export_samosa", "Export Samosa", "Snacks", 2000, true, false, true)).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("ct29_export_tea", 5, "synthetic CSV export count", "ct29-export-tea-count").startsWith("Opening stock confirmed"))
            assertTrue(model.confirmOpeningStock("ct29_export_samosa", 5, "synthetic CSV export count", "ct29-export-samosa-count").startsWith("Opening stock confirmed"))
            assertTrue(model.quickSale(listOf("ct29_export_tea" to 1), "cash", commandId = "ct29-export-cash-sale").startsWith("Quick sale"))
            assertTrue(model.quickSale(listOf("ct29_export_samosa" to 1), "upi_pending", commandId = "ct29-export-upi-pending").startsWith("Quick sale"))
            assertTrue(model.recordExpense("supplies", 500, "cash", "synthetic CSV export expense", "ct29-export-expense").startsWith("Expense recorded"))
        }

        val activity = instrumentation.startActivitySync(Intent(context, DailyReportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun findNode(prefix: String? = null, editText: Boolean = false): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow
                fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if (node == null) return null
                    val text = node.text?.toString().orEmpty()
                    if ((prefix == null || text.startsWith(prefix, ignoreCase = true)) &&
                        (!editText || node.className?.toString()?.endsWith("EditText") == true)) return node
                    for (index in 0 until node.childCount) visit(node.getChild(index))?.let { return it }
                    return null
                }
                return visit(root)
            }
            fun awaitNode(prefix: String? = null, editText: Boolean = false): AccessibilityNodeInfo {
                repeat(100) {
                    findNode(prefix, editText)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("CT-29 export control not found: prefix=$prefix editText=$editText")
            }
            assertTrue(awaitNode(prefix = "Export current report as CSV").performAction(AccessibilityNodeInfo.ACTION_CLICK))

            var pickerText = ""
            val pickerDeadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < pickerDeadline) {
                pickerText = instrumentation.uiAutomation.rootInActiveWindow?.let { root ->
                    val values = mutableListOf<String>()
                    fun collect(node: AccessibilityNodeInfo?) {
                        if (node == null) return
                        node.text?.toString()?.let(values::add)
                        for (index in 0 until node.childCount) collect(node.getChild(index))
                    }
                    collect(root)
                    values.joinToString(" | ")
                }.orEmpty()
                if (pickerText.contains("Downloads", ignoreCase = true) && pickerText.contains("Save", ignoreCase = true)) break
                Thread.sleep(100)
            }
            assertTrue("CreateDocument should be in Downloads with Save available: $pickerText", pickerText.contains("Downloads", true) && pickerText.contains("Save", true))

            val filename = "ct29-nonzero-${System.currentTimeMillis()}.csv"
            android.util.Log.i("CT29ExportTest", "EXPORTED_FILENAME=$filename")
            val nameField = findNode(editText = true)
            assertNotNull("The SAF picker should expose a filename field", nameField)
            assertTrue(requireNotNull(nameField).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, filename)
            }))
            assertTrue(awaitNode(prefix = "Save").performAction(AccessibilityNodeInfo.ACTION_CLICK))

            var completion = ""
            val completionDeadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < completionDeadline) {
                instrumentation.runOnMainSync {
                    val values = mutableListOf<String>()
                    fun collect(view: View) {
                        if (view is TextView) values += view.text.toString()
                        if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
                    }
                    collect(activity.findViewById(android.R.id.content))
                    completion = values.firstOrNull { it.startsWith("Report for ") || it.startsWith("Report export failed") }.orEmpty()
                }
                if (completion.isNotBlank()) break
                Thread.sleep(100)
            }
            assertTrue("The real SAF export should finish; status=$completion", completion.startsWith("Report for ") && completion.contains(" exported."))
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun dailyReportExportCancellationLeavesLedgerUnchanged() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("ct29_cancel_tea", "Cancel Test Tea", "Chai", 1200, true, true, true)).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("ct29_cancel_tea", 4, "synthetic cancellation test", "ct29-cancel-stock").startsWith("Opening stock confirmed"))
            assertTrue(model.quickSale(listOf("ct29_cancel_tea" to 1), "cash", commandId = "ct29-cancel-sale").startsWith("Quick sale"))
        }
        val before = SqliteCounterPersistence(context).use { it.load() ?: error("Seeded synthetic ledger missing") }

        val activity = instrumentation.startActivitySync(Intent(context, DailyReportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun findNode(prefix: String): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow
                fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if (node == null) return null
                    if (node.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) return node
                    for (index in 0 until node.childCount) visit(node.getChild(index))?.let { return it }
                    return null
                }
                return visit(root)
            }
            fun awaitNode(prefix: String): AccessibilityNodeInfo {
                repeat(100) {
                    findNode(prefix)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("CT-29 cancellation control not found: $prefix")
            }

            assertTrue(awaitNode("Export current report as CSV").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            var pickerText = ""
            val pickerDeadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < pickerDeadline) {
                pickerText = instrumentation.uiAutomation.rootInActiveWindow?.let { root ->
                    val values = mutableListOf<String>()
                    fun collect(node: AccessibilityNodeInfo?) {
                        if (node == null) return
                        node.text?.toString()?.let(values::add)
                        for (index in 0 until node.childCount) collect(node.getChild(index))
                    }
                    collect(root)
                    values.joinToString(" | ")
                }.orEmpty()
                if (pickerText.contains("Downloads", true) && pickerText.contains("Save", true)) break
                Thread.sleep(100)
            }
            assertTrue("CreateDocument should be open before cancellation: $pickerText", pickerText.contains("Downloads", true) && pickerText.contains("Save", true))
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            assertTrue("Cancellation result should return to the report", awaitNode("CSV export cancelled. No business data was changed.").text.toString().startsWith("CSV export cancelled"))

            val after = SqliteCounterPersistence(context).use { it.load() ?: error("Ledger missing after cancellation") }
            assertEquals("Cancelling the picker must not alter any persisted business projection", before, after)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun purchaseReceivingScreenShowsPersistedStockAndSupplierPayable() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("tea_packet", "Tea Packet", "Tea", 2500, true, false, true)).startsWith("Product saved"))
        assertTrue(model.saveSupplier("dealer_1", "Local Tea Dealer", "dealer-create").startsWith("Supplier saved"))
        assertTrue(model.confirmOpeningStock("tea_packet", 0, "count before receipt", "dealer-opening-count").contains("0 units"))
        assertTrue(model.receivePurchase("dealer_1", mapOf("tea_packet" to 10), mapOf("tea_packet" to 500), "dealer-receipt", supplierInvoiceReference = "DEALER-INV-01").contains("Received 1 product lines"))
        assertTrue(model.recordSupplierCashPayment("dealer_1", 1000, "dealer-cash-payment").startsWith("Staff-declared cash payment"))
        assertTrue(model.returnPurchase("dealer_1", "dealer-receipt", mapOf("tea_packet" to 1), "damaged sealed pack", "dealer-return").contains("Purchase return recorded"))
        assertTrue(model.createPurchaseOrderDraft("dealer_1", mapOf("tea_packet" to 4), mapOf("tea_packet" to 500), "dealer-order-ui", "dealer-order-ui-create").contains("no stock or payable"))
        assertEquals(9, model.stockLevels()["tea_packet"])
        assertEquals(3500L, model.supplierPayablePaise("dealer_1"))
        assertTrue(model.markPurchaseOrderSent("dealer-order-ui", 0, "dealer-order-ui-sent").contains("marked sent"))
        assertTrue(model.receivePurchaseOrder("dealer-order-ui", mapOf("tea_packet" to 2), "dealer-order-ui-partial", "PO-INV-02").startsWith("Received"))
        assertEquals(11, model.stockLevels()["tea_packet"])
        assertEquals(4500L, model.supplierPayablePaise("dealer_1"))
        assertTrue(model.recordSupplierPayment("dealer_1", 500, "upi", "dealer-upi-payment").startsWith("Staff-declared UPI payment"))
        assertEquals(4000L, model.supplierPayablePaise("dealer_1"))
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, ProcurementActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val strings = mutableListOf<String>()
        fun collect(view: View) {
            if (view is TextView) strings += view.text.toString()
            if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
        }
        collect(activity.findViewById(android.R.id.content))
        assertTrue(strings.contains("Local Tea Dealer"))
        assertTrue(strings.any { it.contains("payable") && it.contains("40.00") })
        assertTrue(strings.any { it.contains("Tea Packet") && it.contains("₹5.00") })
        assertTrue(strings.any { it.contains("staff_declared") && it.contains("₹10.00") })
        assertTrue(strings.any { it.contains("Purchase returns") })
        assertTrue(strings.any { it.contains("upi") && it.contains("staff_declared") && it.contains("5.00") })
        assertTrue(strings.any { it.contains("payable reduction") && it.contains("5.00") })
        assertTrue(strings.any { it.contains("dealer-order-ui") && it.contains("PARTIALLY RECEIVED") })
        assertTrue("Purchase-order summary should show received versus ordered quantities: ${strings.joinToString(" | ")}",
            strings.any { it.contains("2 units received") })
        assertTrue(strings.any { it.contains("order dealer-order-ui") })
        assertTrue(strings.any { it.contains("supplier invoice DEALER-INV-01") })
        assertTrue(strings.any { it.contains("supplier invoice PO-INV-02") })
        instrumentation.runOnMainSync { activity.finish() }
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun procurementPurchaseOrderDraftAndTwoPartialReceiptsUseTheNativeScreen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("ct18_ui_tea", "CT18 UI Tea", "Pantry", 1000, priceConfirmed = true,
                unitLabel = "cup", purchaseUnitLabel = "crate", baseUnitsPerPurchaseUnit = 12)).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("ct18_ui_tea", 5, "synthetic procurement UI baseline", "ct18-ui-stock").contains("Opening stock confirmed"))
            assertTrue(model.saveSupplier("ct18_ui_dealer", "CT18 UI Dealer", "ct18-ui-supplier").startsWith("Supplier saved"))
        }
        val activity = instrumentation.startActivitySync(Intent(context, ProcurementActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun findNode(prefix: String? = null, hintPart: String? = null): AccessibilityNodeInfo {
                var labels = ""
                repeat(120) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    var found: AccessibilityNodeInfo? = null
                    val observed = mutableListOf<String>()
                    fun visit(node: AccessibilityNodeInfo) {
                        val text = node.text?.toString()
                        val hint = node.hintText?.toString()
                        if (text != null) observed += text
                        if (hint != null) observed += "hint:$hint"
                        val matches = when {
                            prefix != null -> text?.startsWith(prefix, ignoreCase = true) == true
                            hintPart != null -> hint?.contains(hintPart, ignoreCase = true) == true
                            else -> false
                        }
                        if (found == null && matches) found = node
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::visit)
                    }
                    if (root != null) visit(root)
                    labels = observed.joinToString(" | ")
                    found?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Procurement UI node not found: prefix=$prefix hint=$hintPart; UI=$labels")
            }
            fun click(prefix: String) {
                repeat(120) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun activate(node: AccessibilityNodeInfo?): Boolean {
                        if (node == null) return false
                        if (node.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) {
                            var target: AccessibilityNodeInfo? = node
                            while (target != null) {
                                if (target.isClickable && target.isEnabled && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                                target = target.parent
                            }
                        }
                        for (index in 0 until node.childCount) if (activate(node.getChild(index))) return true
                        return false
                    }
                    if (activate(root)) return
                    Thread.sleep(100)
                }
                assertTrue("Could not click procurement control '$prefix' or its clickable parent", false)
            }
            fun clickNodeOrClickableParent(node: AccessibilityNodeInfo) {
                var candidate: AccessibilityNodeInfo? = node
                while (candidate != null) {
                    if (candidate.isClickable && candidate.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                    candidate = candidate.parent
                }
                throw AssertionError("No clickable node or parent for ${node.text}")
            }
            fun setField(hint: String, value: String) {
                val field = findNode(hintPart = hint)
                assertTrue("Could not fill '$hint'", field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }))
                assertEquals("Field '$hint' did not retain the entered value", value, field.refresh().let { field.text?.toString() })
            }
            fun assertStockAndPayable(stock: Int, payablePaise: Long) {
                CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                    assertEquals(stock, model.stockLevels()["ct18_ui_tea"])
                    assertEquals(payablePaise, model.supplierPayablePaise("ct18_ui_dealer"))
                }
            }

            click("Create purchase order draft")
            clickNodeOrClickableParent(findNode(prefix = "Coffee"))
            click("CT18 UI Tea")
            setField("Ordered quantity in crate", "4")
            setField("Estimated cost per cup in rupees", "5")
            click("Save draft")
            assertStockAndPayable(stock = 5, payablePaise = 0)
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                assertEquals("Draft pack quantity should convert to stored base-unit quantity", 48,
                    model.purchaseOrderDrafts().single().lines.single().orderedQuantity)
                assertTrue(model.auditEvents().any { it.contains("purchase_units=ct18_ui_tea:4:crate:12:48:cup") })
            }

            click("Edit draft ")
            setField("Quantity in cup", "60")
            setField("Estimated cost per cup", "6")
            click("Save changes")
            assertStockAndPayable(stock = 5, payablePaise = 0)
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                val draft = model.purchaseOrderDrafts().single()
                assertEquals("An edit increments the draft revision", 1, draft.revision)
                assertEquals(60, draft.lines.single().orderedQuantity)
                assertEquals(600, draft.lines.single().unitCostPaise)
                assertEquals(36000L, draft.totalPaise)
                assertTrue(model.auditEvents().any { it.contains("purchase_order.draft_updated") && it.contains("lines_before=") && it.contains("lines_after=") })
                assertTrue(model.purchaseHistory().isEmpty())
            }

            click("Mark ")
            click("Mark sent")
            assertStockAndPayable(stock = 5, payablePaise = 0)

            click("Receive delivery for ")
            setField("Supplier invoice reference", "CT18-INV-1")
            setField("remaining 60", "2")
            click("Post received stock")
            assertStockAndPayable(stock = 7, payablePaise = 1200)
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                assertEquals("PARTIALLY RECEIVED", model.purchaseOrderState(model.purchaseOrderDrafts().single()))
            }

            click("Receive delivery for ")
            setField("remaining 58", "58")
            click("Post received stock")
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                assertEquals(65, model.stockLevels()["ct18_ui_tea"])
                assertEquals(36000L, model.supplierPayablePaise("ct18_ui_dealer"))
                val order = model.purchaseOrderDrafts().single()
                assertEquals(PurchaseOrderStatus.SENT, order.status)
                assertEquals("RECEIVED", model.purchaseOrderState(order))
                assertEquals(60, model.purchaseOrderReceivedQuantities(order.purchaseOrderId)["ct18_ui_tea"])
                assertEquals(2, model.purchaseHistory().count { it.purchaseOrderId == order.purchaseOrderId })
                assertEquals("CT18-INV-1", model.purchaseHistory().first { it.supplierInvoiceReference != null }.supplierInvoiceReference)
                assertEquals(2, model.stockMovements().count { it.reason == "purchase_receipt" })
                assertTrue(model.auditEvents().any { it.contains("purchase.received") && it.contains("purchase_order=") })
            }

            click("Record supplier payment")
            setField("Existing supplier ID", "ct18_ui_dealer")
            setField("Cash amount in rupees", "0")
            click("Record payment")
            assertTrue(findNode(prefix = "Enter a positive exact-paise amount.").text.contains("No payment recorded"))
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                assertEquals(65, model.stockLevels()["ct18_ui_tea"])
                assertEquals(36000L, model.supplierPayablePaise("ct18_ui_dealer"))
                assertTrue(model.supplierPaymentHistory().isEmpty())
                assertEquals(0, model.expenseHistory().size)
                assertFalse(model.auditEvents().any { it.contains("supplier.payment_recorded") })
            }

            click("Record supplier payment")
            setField("Existing supplier ID", "ct18_ui_dealer")
            setField("Cash amount in rupees", "5")
            click("Record payment")
            val paymentConfirmation = findNode(prefix = "Staff-declared cash payment")
            assertTrue("The supplier payment should be committed before reading the persisted ledger", paymentConfirmation.text?.contains("recorded", ignoreCase = true) == true)
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                assertEquals(65, model.stockLevels()["ct18_ui_tea"])
                assertEquals(35500L, model.supplierPayablePaise("ct18_ui_dealer"))
                val payment = model.supplierPaymentHistory().single()
                assertEquals(500, payment.amountPaise)
                assertEquals("cash", payment.method)
                assertEquals("staff_declared", payment.status)
                assertEquals(0, model.expenseHistory().size)
                assertEquals(2, model.stockMovements().count { it.reason == "purchase_receipt" })
                assertTrue(model.auditEvents().any { it.contains("supplier.payment_recorded") && it.contains("status=staff_declared") })
            }
            click("Return unused stock from receipt")
            clickNodeOrClickableParent(findNode(prefix = "CT18 UI Tea"))
            click("CT18 UI Tea")
            setField("Return quantity", "1")
            setField("Reason for return", "Damaged outer pack")
            click("Review return")
            click("Confirm return")
            findNode(prefix = "Purchase return recorded")
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                assertEquals("One returned unit is deducted exactly once", 64, model.stockLevels()["ct18_ui_tea"])
                assertEquals("Return reduces payable without deleting the supplier payment", 34900L, model.supplierPayablePaise("ct18_ui_dealer"))
                val returned = model.purchaseReturnHistory().single()
                assertEquals(1, returned.lines.single().quantity)
                assertEquals("ct18_ui_tea", returned.lines.single().productId)
                assertEquals(600L, returned.totalPaise)
                assertEquals(500, model.supplierPaymentHistory().single().amountPaise)
                assertEquals(1, model.stockMovements().count { it.reason == "purchase_return" })
                assertTrue(model.auditEvents().any { it.contains("purchase.returned") && it.contains("Damaged outer pack") })
                CounterSnapshotIntegrity.requireConsistent(SqliteCounterPersistence(context).use { it.load()!! })
            }
            click("View supplier details")
            assertTrue(findNode(prefix = "Current payable:").text.contains("349.00"))
            assertTrue(findNode(prefix = "₹5.00 · Staff-declared cash").text.contains("Staff-declared cash"))
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun purchaseOrderDraftLineReplacementPersistsAndKeepsLedgerUntouched() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.clear()
        LocalSessionState.establish("Synthetic Draft Edit Owner")
        try {
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                val tea = TapriProduct("po_edit_sql_tea", "Edit SQL Tea", "Pantry", 1000, priceConfirmed = true)
                val bun = TapriProduct("po_edit_sql_bun", "Edit SQL Bun", "Bakery", 1200, priceConfirmed = true)
                val bread = TapriProduct("po_edit_sql_bread", "Edit SQL Bread", "Bakery", 1400, priceConfirmed = true)
                listOf(tea, bun, bread).forEachIndexed { index, product ->
                    assertTrue(model.saveProduct(product).startsWith("Product saved"))
                    assertTrue(model.confirmOpeningStock(product.productId, 8, "draft line edit fixture", "po-edit-sql-stock-$index").contains("Opening stock"))
                }
                assertTrue(model.saveSupplier("po_edit_sql_supplier_a", "Draft Supplier A", "po-edit-sql-supplier-a").startsWith("Supplier saved"))
                assertTrue(model.saveSupplier("po_edit_sql_supplier_b", "Draft Supplier B", "po-edit-sql-supplier-b").startsWith("Supplier saved"))
                assertTrue(model.createPurchaseOrderDraft("po_edit_sql_supplier_a", mapOf(tea.productId to 2, bun.productId to 3), mapOf(tea.productId to 500, bun.productId to 600), "po-edit-sql-1", "po-edit-sql-create").startsWith("Purchase order draft"))
                val order = model.purchaseOrderDrafts().single()
                val stockBefore = model.stockLevels()
                assertTrue(model.updatePurchaseOrderDraft(order.purchaseOrderId, order.revision, "po_edit_sql_supplier_b",
                    mapOf(tea.productId to 4, bread.productId to 5), mapOf(tea.productId to 700, bread.productId to 800), "po-edit-sql-update").startsWith("Purchase order draft"))
                assertEquals(stockBefore, model.stockLevels())
                assertEquals(0L, model.supplierPayablePaise("po_edit_sql_supplier_a"))
                assertEquals(0L, model.supplierPayablePaise("po_edit_sql_supplier_b"))
                assertTrue(model.purchaseHistory().isEmpty())
            }
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { reopened ->
                val saved = reopened.purchaseOrderDrafts().single()
                assertEquals("po_edit_sql_supplier_b", saved.supplierId)
                assertEquals(1, saved.revision)
                assertEquals(mapOf("po_edit_sql_tea" to 4, "po_edit_sql_bread" to 5), saved.lines.associate { it.productId to it.orderedQuantity })
                assertEquals(mapOf("po_edit_sql_tea" to 700, "po_edit_sql_bread" to 800), saved.lines.associate { it.productId to it.unitCostPaise })
                assertEquals("DRAFT", reopened.purchaseOrderState(saved))
                CounterSnapshotIntegrity.requireConsistent(SqliteCounterPersistence(context).use { it.load()!! })
            }
        } finally {
            LocalSessionState.clear()
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun procurementPaymentDialogRecordsUpiAsStaffDeclaredWithoutChangingCashDrawer() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val seed = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(seed.saveProduct(TapriProduct("supplier_ui_tea", "Supplier UI Tea", "Tea", 1000, true, false, true)).startsWith("Product saved"))
        assertTrue(seed.saveSupplier("supplier_ui_dealer", "Supplier UI Dealer", "supplier-ui-add").startsWith("Supplier saved"))
        assertTrue(seed.confirmOpeningStock("supplier_ui_tea", 0, "supplier UI count", "supplier-ui-count").contains("0 units"))
        assertTrue(seed.receivePurchase("supplier_ui_dealer", mapOf("supplier_ui_tea" to 2), mapOf("supplier_ui_tea" to 500), "supplier-ui-receipt").startsWith("Received"))
        assertTrue(seed.openCashDrawer(10000, "supplier-ui-drawer").startsWith("Cash drawer opened"))
        val drawerId = seed.activeCashDrawer()!!.sessionId
        seed.close()

        val activity = instrumentation.startActivitySync(Intent(context, ProcurementActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitNode(prefix: String? = null, hint: String? = null, className: String? = null): AccessibilityNodeInfo {
                var lastTree = "<no active window>"
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    var selected: AccessibilityNodeInfo? = null
                    if (root != null) {
                        val labels = mutableListOf<String>()
                        fun visit(node: AccessibilityNodeInfo) {
                            node.text?.toString()?.let(labels::add)
                            node.hintText?.toString()?.let(labels::add)
                            val matches = when {
                                prefix != null -> node.text?.toString()?.startsWith(prefix, true) == true
                                hint != null -> node.hintText?.toString()?.equals(hint, true) == true
                                else -> node.className?.toString() == className
                            }
                            if (selected == null && matches) selected = node
                            for (index in 0 until node.childCount) node.getChild(index)?.let(::visit)
                        }
                        visit(root)
                        lastTree = labels.joinToString(" | ")
                    }
                    selected?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Supplier payment UI node not found: prefix=$prefix hint=$hint class=$className; UI=$lastTree")
            }
            fun click(prefix: String) { assertTrue("Could not activate $prefix", awaitNode(prefix = prefix).performAction(AccessibilityNodeInfo.ACTION_CLICK)) }
            fun enter(hint: String, value: String) {
                assertTrue(awaitNode(hint = hint, className = EditText::class.java.name).performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT,
                    Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
                ))
            }

            click("Record supplier payment")
            enter("Existing supplier ID", "supplier_ui_dealer")
            enter("Cash amount in rupees", "5.00")
            assertTrue(awaitNode(className = Spinner::class.java.name).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            click("UPI")
            click("Record payment")
            // Accessibility clicks are asynchronous relative to the caller. Wait for the
            // activity's committed-result feedback before reopening the encrypted store.
            awaitNode(prefix = "Staff-declared UPI payment")

            var reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val payment = reopened.supplierPaymentHistory().single()
            assertEquals("upi", payment.method)
            assertEquals("staff_declared", payment.status)
            assertEquals(null, payment.drawerSessionId)
            assertEquals(500L, reopened.supplierPayablePaise("supplier_ui_dealer"))
            assertEquals(10000L, reopened.expectedCashPaise(drawerId))
            assertTrue(SqliteCounterPersistence(context).use { auditStore ->
                auditStore.loadAuditRecords().any { it.event.contains("supplier.payment_recorded") && it.event.contains("method=upi status=staff_declared") }
            })
            CounterSnapshotIntegrity.requireConsistent(SqliteCounterPersistence(context).use { it.load()!! })
            reopened.close()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            Thread.sleep(200)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun supplierDirectorySearchOpensIsolatedSupplierLedgerDetails() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val seed = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(seed.saveProduct(TapriProduct("supplier_detail_tea", "Supplier Detail Tea", "Tea", 1000, true, false, true)).startsWith("Product saved"))
        assertTrue(seed.saveSupplier("alpha_dealer", "Alpha Dealer", "supplier-detail-alpha").startsWith("Supplier saved"))
        assertTrue(seed.saveSupplier("beta_dealer", "Beta Dealer", "supplier-detail-beta").startsWith("Supplier saved"))
        assertTrue(seed.confirmOpeningStock("supplier_detail_tea", 0, "synthetic supplier detail baseline", "supplier-detail-count").contains("0 units"))
        assertTrue(seed.receivePurchase("alpha_dealer", mapOf("supplier_detail_tea" to 2), mapOf("supplier_detail_tea" to 500), "supplier-detail-alpha-receipt", supplierInvoiceReference = "ALPHA-INV-1").startsWith("Received"))
        assertTrue(seed.recordSupplierPayment("alpha_dealer", 300, "cash", "supplier-detail-alpha-payment").startsWith("Staff-declared cash payment"))
        assertTrue(seed.receivePurchase("beta_dealer", mapOf("supplier_detail_tea" to 1), mapOf("supplier_detail_tea" to 900), "supplier-detail-beta-receipt").startsWith("Received"))
        seed.close()

        var directory: ProcurementActivity? = null
        var details: SupplierDetailsActivity? = null
        val detailsMonitor = android.app.Instrumentation.ActivityMonitor(SupplierDetailsActivity::class.java.name, null, false)
        try {
            instrumentation.addMonitor(detailsMonitor)
            directory = instrumentation.startActivitySync(Intent(context, ProcurementActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ProcurementActivity
            fun awaitNode(prefix: String? = null, hint: String? = null, className: String? = null): AccessibilityNodeInfo {
                var lastTree = "<no active window>"
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    var selected: AccessibilityNodeInfo? = null
                    if (root != null) {
                        try {
                            val labels = mutableListOf<String>()
                            fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                                node.text?.toString()?.let(labels::add)
                                node.hintText?.toString()?.let(labels::add)
                                val matches = when {
                                    prefix != null -> node.text?.toString()?.startsWith(prefix, true) == true
                                    hint != null -> node.hintText?.toString()?.equals(hint, true) == true
                                    else -> node.className?.toString() == className
                                }
                                if (matches) return AccessibilityNodeInfo.obtain(node)
                                for (index in 0 until node.childCount) {
                                    val child = node.getChild(index) ?: continue
                                    val match = try { visit(child) } finally { child.recycle() }
                                    if (match != null) return match
                                }
                                return null
                            }
                            selected = visit(root)
                            lastTree = labels.joinToString(" | ")
                        } finally {
                            root.recycle()
                        }
                    }
                    selected?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Supplier UI node not found: prefix=$prefix hint=$hint class=$className; UI=$lastTree")
            }
            fun useNode(prefix: String? = null, hint: String? = null, className: String? = null, action: (AccessibilityNodeInfo) -> Unit) {
                val node = awaitNode(prefix, hint, className)
                try { action(node) } finally { node.recycle() }
            }
            fun clickNode(prefix: String) = useNode(prefix = prefix) {
                assertTrue("Could not select supplier control: $prefix", it.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            fun setText(hint: String, value: String) = useNode(hint = hint, className = EditText::class.java.name) {
                assertTrue("Could not enter supplier field: $hint", it.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT,
                    Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
                ))
            }
            useNode(hint = "Search suppliers by name or ID", className = EditText::class.java.name) {
                assertTrue(it.performAction(
                    AccessibilityNodeInfo.ACTION_SET_TEXT,
                    Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Alpha") }
                ))
            }
            useNode(prefix = "Alpha Dealer") { assertTrue(it.text.toString().contains("Alpha Dealer")) }
            val treeRoot = instrumentation.uiAutomation.rootInActiveWindow
            val directoryActions = try {
                treeRoot?.findAccessibilityNodeInfosByText("View supplier details").orEmpty()
            } finally {
                treeRoot?.recycle()
            }
            try {
                assertEquals("Search should leave one supplier card in the directory", 1, directoryActions.size)
            } finally {
                directoryActions.forEach(AccessibilityNodeInfo::recycle)
            }
            clickNode("View supplier details")

            details = detailsMonitor.waitForActivityWithTimeout(5_000) as? SupplierDetailsActivity
            assertNotNull("Supplier details should open from the filtered directory", details)
            val strings = mutableListOf<String>()
            fun collect(view: View) {
                if (view is TextView) strings += view.text.toString()
                if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
            }
            collect(details!!.findViewById(android.R.id.content))
            assertTrue(strings.contains("Alpha Dealer"))
            assertTrue(strings.contains("Supplier ID: alpha_dealer"))
            assertTrue(strings.contains("Current payable: ₹7.00"))
            assertTrue(strings.any { it.contains("ALPHA-INV-1") && it.contains("Supplier Detail Tea") })
            assertTrue(strings.any { it.contains("Staff-declared cash") && it.contains("₹3.00") })
            assertFalse("A supplier profile must not expose another supplier's records", strings.any { it.contains("Beta Dealer") || it.contains("beta_dealer") })

            clickNode("Edit supplier profile")
            setText("Supplier / dealer name", "Alpha Dealer Updated")
            setText("Business phone (optional)", "+91 98765 43210")
            clickNode("Save")
            useNode(prefix = "Alpha Dealer Updated") { assertTrue(it.text.toString().contains("Alpha Dealer Updated")) }
            val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            assertEquals("Alpha Dealer Updated", reopened.suppliers().single { it.supplierId == "alpha_dealer" }.name)
            assertEquals("+91 98765 43210", reopened.suppliers().single { it.supplierId == "alpha_dealer" }.phone)
            assertEquals(700L, reopened.supplierPayablePaise("alpha_dealer"))
            assertTrue(reopened.auditEvents().any { it.contains("supplier.saved") && it.contains("contact=set") && !it.contains("98765") })
            reopened.close()
        } finally {
            instrumentation.removeMonitor(detailsMonitor)
            instrumentation.runOnMainSync { details?.finish(); directory?.finish() }
            Thread.sleep(200)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun schemaV8ToV16CreatesOwnerCredentialTableAndOrderDatesAndPreservesExistingOrders() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context))
        assertTrue(model.saveProduct(TapriProduct("chai", "Regular Chai", "Chai", 1500, true, false, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("chai", 5, "synthetic migration fixture", "v8-opening-stock").contains("5 units"))
        val saleResult = model.quickSale(listOf("chai" to 1), "cash", commandId = "v8-existing-sale")
        assertTrue(saleResult, saleResult.startsWith("Quick sale"))
        model.close()

        val legacy = SqliteCounterPersistence(context)
        val database = legacy.writableDatabase
        database.execSQL("DROP TABLE supplier_payments")
        database.execSQL("DROP TABLE purchase_receipt_lines")
        database.execSQL("DROP TABLE purchase_receipts")
        database.execSQL("DROP TABLE suppliers")
        database.execSQL("DROP TABLE purchase_return_lines")
        database.execSQL("DROP TABLE purchase_returns")
        database.execSQL("DROP TABLE expenses")
        database.execSQL("DROP TABLE cash_drawer_movements")
        database.execSQL("DROP TABLE cash_drawer_sessions")
        database.execSQL("DROP TABLE cash_closing_reviews")
        database.execSQL("CREATE TABLE payment_entries_v8(entry_id TEXT PRIMARY KEY,order_no INTEGER,customer_id TEXT,amount_paise INTEGER NOT NULL,method TEXT NOT NULL,status TEXT NOT NULL,kind TEXT NOT NULL,related_entry_id TEXT,created_at INTEGER NOT NULL)")
        database.execSQL("INSERT INTO payment_entries_v8 SELECT entry_id,order_no,customer_id,amount_paise,method,status,kind,related_entry_id,created_at FROM payment_entries")
        database.execSQL("DROP TABLE payment_entries")
        database.execSQL("ALTER TABLE payment_entries_v8 RENAME TO payment_entries")
        database.execSQL("ALTER TABLE orders DROP COLUMN created_at")
        database.version = 8
        legacy.close()

        val upgraded = SqliteCounterPersistence(context)
        val restored = CounterModel(upgraded)
        assertEquals(1, restored.allOrders().size)
        assertEquals(1500, restored.allOrders().single().salePaise)
        assertEquals(0L, restored.allOrders().single().createdAtEpochMs)
        assertTrue(restored.suppliers().isEmpty())
        assertEquals(SqliteCounterPersistence.DATABASE_VERSION, upgraded.readableDatabase.version)
        assertTrue(upgraded.readableDatabase.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='local_owner_credentials'", null).use { it.moveToFirst() })
        restored.close()
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun staffShiftCashHandoverAndSessionSummaryPersistAcrossEncryptedReopenAndRender() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        LocalSessionState.establishStaff("shift-owner-local-id", "Morning operator", StaffRole.CASHIER)
        var model = CounterModel(SqliteCounterPersistence(context))
        assertTrue(model.confirmOpeningStock("chai", 10, "synthetic shift test stock", "shift-stock-ui").contains("10 units"))
        assertTrue(model.startAuthenticatedStaffShift(5_000, "shift-open-ui").contains("signed-in local account"))
        LocalSessionState.establishStaff("another-cashier-id", "Another Cashier", StaffRole.CASHIER)
        assertTrue(model.endStaffShift(5_000, "Evening operator", "unauthorized attempt", "shift-end-denied-ui").contains("Only the shift owner or a manager"))
        assertEquals(null, model.activeCashDrawer()?.closedAt)
        LocalSessionState.establishStaff("shift-owner-local-id", "Morning operator", StaffRole.CASHIER)
        assertTrue(model.quickSale(listOf("chai" to 1), "cash", commandId = "shift-sale-ui").startsWith("Quick sale"))
        assertTrue(model.endStaffShift(6_500, "Evening operator", "Till counted together", "shift-end-ui").contains("matched"))
        model.close()
        model = CounterModel(SqliteCounterPersistence(context))
        val shift = model.cashDrawerHistory().single()
        assertEquals("Morning operator", shift.staffLabel)
        assertEquals("Evening operator", shift.handoverToLabel)
        assertEquals("Till counted together", shift.handoverNote)
        assertEquals("shift-owner-local-id", shift.staffActorId)
        assertEquals(6_500L, model.expectedCashPaise(shift.sessionId))
        assertTrue(model.auditEvents().any { it.contains("staff_shift.started") && it.contains("Morning operator") })
        assertTrue(model.auditEvents().any { it.contains("staff_shift.ended") && it.contains("Evening operator") })
        model.close()

        val activity = InstrumentationRegistry.getInstrumentation().startActivitySync(Intent(context, StaffShiftsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val strings = mutableListOf<String>()
        fun collect(view: View) { if (view is TextView) strings += view.text.toString(); if (view is ViewGroup) for (i in 0 until view.childCount) collect(view.getChildAt(i)) }
        collect(activity.findViewById(android.R.id.content))
        assertTrue(strings.any { it.contains("Morning operator") })
        assertTrue(strings.any { it.contains("Evening operator") })
        assertTrue(strings.any { it.contains("variance") && it.contains("65.00") })
        instrumentation.runOnMainSync { activity.finish() }
        context.deleteDatabase("chai_tapri_counter.db")
        LocalSessionState.establish("Test Owner")
    }

    @Test fun staffShiftHandoverCanBindEnabledReceivingAccountAndSurvivesReopen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic test owner")
        assertTrue(LocalStaffAuth.create(context, "receiver01", "Receiving Cashier", StaffRole.CASHIER, "456789".toCharArray()))
        LocalSessionState.establishStaff("shift-owner-01", "Opening Cashier", StaffRole.CASHIER)
        var model = CounterModel(SqliteCounterPersistence(context))
        assertTrue(model.startAuthenticatedStaffShift(2_000, "verified-handover-open").contains("Shift started"))
        assertTrue(model.endStaffShift(2_000, "Wrong Name", commandId = "verified-handover-mismatch", handoverToStaffId = "receiver01").contains("does not match"))
        assertNull(model.activeCashDrawer()?.closedAt)
        assertTrue(model.endStaffShift(2_000, "Receiving Cashier", commandId = "verified-handover-close", handoverToStaffId = "receiver01").contains("matched"))
        model.close()

        val legacyV32 = SqliteCounterPersistence(context)
        legacyV32.writableDatabase.execSQL("ALTER TABLE cash_drawer_sessions DROP COLUMN handover_received_at")
        legacyV32.writableDatabase.execSQL("ALTER TABLE cash_drawer_sessions DROP COLUMN handover_received_cash_paise")
        legacyV32.writableDatabase.version = 32
        legacyV32.close()
        model = CounterModel(SqliteCounterPersistence(context))
        var session = model.cashDrawerHistory().single()
        assertEquals("receiver01", session.handoverToStaffId)
        assertEquals("Receiving Cashier", session.handoverToLabel)
        assertNull(session.handoverReceivedAt)
        LocalSessionState.establishStaff("different-cashier", "Different Cashier", StaffRole.CASHIER)
        assertTrue(model.acknowledgeStaffHandover(session.sessionId, 2_000, "wrong-handover-recipient").contains("designated receiving account"))
        LocalSessionState.establishStaff("receiver01", "Receiving Cashier", StaffRole.CASHIER)
        model.close()
        val activity = InstrumentationRegistry.getInstrumentation().startActivitySync(Intent(context, StaffShiftsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val visible = mutableListOf<String>()
        fun collectVisibleText(view: View) { if (view is TextView) visible += view.text.toString(); if (view is ViewGroup) for (index in 0 until view.childCount) collectVisibleText(view.getChildAt(index)) }
        collectVisibleText(activity.findViewById(android.R.id.content))
        assertTrue(visible.any { it.contains("Handover acknowledgement: pending") })
        assertTrue(visible.any { it.contains("Acknowledge cash received for Opening Cashier") })
        InstrumentationRegistry.getInstrumentation().runOnMainSync { activity.finish() }
        model = CounterModel(SqliteCounterPersistence(context))
        assertTrue(model.acknowledgeStaffHandover(session.sessionId, 1_800, "receiver-handover-count").contains("unresolved difference"))
        assertTrue(model.acknowledgeStaffHandover(session.sessionId, 1_800, "receiver-handover-count").contains("Duplicate command"))
        assertEquals(2_000L, model.expectedCashPaise(session.sessionId))
        model.close()
        model = CounterModel(SqliteCounterPersistence(context))
        session = model.cashDrawerHistory().single()
        assertEquals(1_800, session.handoverReceivedCashPaise)
        assertNotNull(session.handoverReceivedAt)
        assertEquals(2_000L, model.expectedCashPaise(session.sessionId))
        assertTrue(model.auditRecords().any { it.event.contains("staff_shift.handover_received") && it.actorId == "receiver01" })
        assertTrue(model.auditEvents().any { it.contains("handover_to_staff_id=receiver01") })
        model.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun authenticatedStaffShiftCanStartAndEndThroughNativeUi() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Morning Cashier")
        assertTrue(LocalStaffAuth.create(context, "shift-recipient-a", "Evening Cashier", StaffRole.CASHIER, "111111".toCharArray()))
        assertTrue(LocalStaffAuth.create(context, "shift-recipient-b", "Evening Cashier", StaffRole.CASHIER, "222222".toCharArray()))
        LocalSessionState.establishStaff("shift-ui-owner-id", "Morning Cashier", StaffRole.MANAGER)
        val activity = instrumentation.startActivitySync(
            Intent(context, StaffShiftsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        try {
            fun find(textPrefix: String? = null, hintPrefix: String? = null, contentDescriptionPrefix: String? = null): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
                fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    val text = node.text?.toString().orEmpty()
                    val hint = node.hintText?.toString().orEmpty()
                    val description = node.contentDescription?.toString().orEmpty()
                    if ((textPrefix != null && text.startsWith(textPrefix, ignoreCase = true)) ||
                        (hintPrefix != null && hint.startsWith(hintPrefix, ignoreCase = true)) ||
                        (contentDescriptionPrefix != null && description.startsWith(contentDescriptionPrefix, ignoreCase = true))) return node
                    for (index in 0 until node.childCount) node.getChild(index)?.let { visit(it)?.let { match -> return match } }
                    return null
                }
                return visit(root)
            }
            fun await(textPrefix: String? = null, hintPrefix: String? = null, contentDescriptionPrefix: String? = null): AccessibilityNodeInfo {
                val deadline = System.currentTimeMillis() + 15_000
                while (System.currentTimeMillis() < deadline) {
                    find(textPrefix, hintPrefix, contentDescriptionPrefix)?.let { return it }
                    instrumentation.uiAutomation.rootInActiveWindow?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                val visible = mutableListOf<String>()
                instrumentation.uiAutomation.rootInActiveWindow?.let { root ->
                    fun collect(node: AccessibilityNodeInfo) {
                        node.text?.toString()?.takeIf(String::isNotBlank)?.let(visible::add)
                        node.hintText?.toString()?.takeIf(String::isNotBlank)?.let(visible::add)
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
                    }
                    collect(root)
                }
                throw AssertionError("Shift UI control not found: text=$textPrefix hint=$hintPrefix; visible=${visible.joinToString(" | ")}")
            }
            fun awaitExact(text: String): AccessibilityNodeInfo {
                val deadline = System.currentTimeMillis() + 15_000
                while (System.currentTimeMillis() < deadline) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun visit(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                        if (node.text?.toString()?.equals(text, ignoreCase = true) == true) return node
                        for (index in 0 until node.childCount) node.getChild(index)?.let { visit(it)?.let { match -> return match } }
                        return null
                    }
                    root?.let(::visit)?.let { return it }
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                val visible = mutableListOf<String>()
                instrumentation.uiAutomation.rootInActiveWindow?.let { root ->
                    fun collect(node: AccessibilityNodeInfo) {
                        node.text?.toString()?.takeIf(String::isNotBlank)?.let(visible::add)
                        node.contentDescription?.toString()?.takeIf(String::isNotBlank)?.let(visible::add)
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
                    }
                    collect(root)
                }
                throw AssertionError("Exact shift action not found: $text; visible=${visible.joinToString(" | ")}")
            }
            fun click(text: String) {
                val node = awaitExact(text)
                assertTrue("Could not activate $text", node.performAction(AccessibilityNodeInfo.ACTION_CLICK) ||
                    node.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
            }
            fun enter(hint: String, value: String) {
                val node = await(hintPrefix = hint)
                val arguments = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }
                assertTrue("Could not enter $hint", node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments))
            }
            click("Start shift for Morning Cashier")
            enter("Counted opening cash in rupees", "50.00")
            click("Start")
            await(textPrefix = "Morning Cashier · Signed-in local account")
            val started = SqliteCounterPersistence(context).use { it.load()!! }
            assertEquals("shift-ui-owner-id", started.cashDrawerSessions.single().staffActorId)
            assertEquals(5_000, started.cashDrawerSessions.single().openingCashPaise)

            click("End shift and record handover")
            enter("Counted cash in rupees", "50.00")
            click("Choose verified receiving staff account")
            click("Evening Cashier (ID: shift-recipient-b)")
            enter("Handover note", "Till counted at shift change")
            click("Record handover")
            await(textPrefix = "Morning Cashier · ENDED")

            val finished = SqliteCounterPersistence(context).use { it.load()!! }
            val shift = finished.cashDrawerSessions.single()
            assertNotNull(shift.closedAt)
            assertEquals("shift-ui-owner-id", shift.staffActorId)
            assertEquals("Evening Cashier", shift.handoverToLabel)
            assertEquals("shift-recipient-b", shift.handoverToStaffId)
            assertEquals("Till counted at shift change", shift.handoverNote)
            assertEquals(5_000, shift.closingCashPaise)
            assertTrue(finished.auditEvents.any { it.contains("staff_shift.started") && it.contains("shift-ui-owner-id") })
            assertTrue(finished.auditEvents.any { it.contains("staff_shift.ended") && it.contains("Evening Cashier") })
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            LocalSessionState.clear()
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun schemaV29AddsShiftActorIdWithoutChangingExistingShiftRecords() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.clear()
        var model = CounterModel(SqliteCounterPersistence(context))
        assertTrue(model.startStaffShift("Legacy Shift Label", 4_500, "legacy-v29-shift-open").contains("Shift started"))
        assertTrue(model.endStaffShift(4_500, "Receiver Label", "legacy shift note", "legacy-v29-shift-close").contains("matched"))
        val original = model.cashDrawerHistory().single()
        model.close()

        val legacy = SqliteCounterPersistence(context)
        legacy.writableDatabase.execSQL("ALTER TABLE cash_drawer_sessions DROP COLUMN staff_actor_id")
        legacy.writableDatabase.version = 29
        legacy.close()

        model = CounterModel(SqliteCounterPersistence(context))
        val restored = model.cashDrawerHistory().single()
        assertEquals(34, SqliteCounterPersistence.DATABASE_VERSION)
        assertEquals(original.sessionId, restored.sessionId)
        assertEquals(original.staffLabel, restored.staffLabel)
        assertEquals(original.openingCashPaise, restored.openingCashPaise)
        assertEquals(original.closingCashPaise, restored.closingCashPaise)
        assertEquals(original.handoverToLabel, restored.handoverToLabel)
        assertEquals(original.handoverNote, restored.handoverNote)
        assertNull(restored.staffActorId)
        assertEquals(4_500L, model.expectedCashPaise(restored.sessionId))
        model.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun expenseRecordIsAuditedAndPersistsAcrossEncryptedDatabaseReopenAndScreenLaunch() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context))
        val beforeRecord = System.currentTimeMillis()
        assertTrue(model.recordExpense("electricity", 3450, "cash", "synthetic monthly bill", "expense-ui").startsWith("Expense recorded"))
        val afterRecord = System.currentTimeMillis()
        model.close()

        val reopened = CounterModel(SqliteCounterPersistence(context))
        assertEquals(3450L, reopened.totalExpensesPaise())
        assertEquals("staff_declared", reopened.expenseHistory().single().status)
        val recordedAt = reopened.expenseHistory().single().recordedAtEpochMs
        assertTrue(recordedAt != null && recordedAt in beforeRecord..afterRecord)
        assertEquals(3450L, ExpenseHistorySummary.daily(reopened.expenseHistory(), java.time.ZoneId.systemDefault()).single().totalPaise)
        assertEquals("Duplicate command ignored.", reopened.recordExpense("electricity", 3450, "cash", "synthetic monthly bill", "expense-ui"))
        assertTrue(reopened.auditEvents().any { it.contains("expense.recorded category=electricity") })
        reopened.close()

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(context, ExpensesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val strings = mutableListOf<String>()
        fun collect(view: View) {
            if (view is TextView) strings += view.text.toString()
            if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
        }
        collect(activity.findViewById(android.R.id.content))
        assertTrue(strings.any { it.contains("total:") && it.contains("34.50") })
        assertTrue(strings.any { it.contains("Daily totals") && it.contains("device-local") })
        assertTrue(strings.any { it.contains(java.time.Instant.ofEpochMilli(recordedAt!!).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()) && it.contains("34.50") })
        assertTrue(strings.any { it.contains("electricity") && it.contains("staff_declared") })
        instrumentation.runOnMainSync { activity.finish() }
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun expenseHistoryShowsDeviceLocalAuditActorWithIdentityLimit() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        var activity: ExpensesActivity? = null
        LocalSessionState.establish("Synthetic Expense Owner")
        try {
            CounterModel(SqliteCounterPersistence(context)).use { model ->
                assertTrue(model.recordExpense("wages", 1_250, "cash", "synthetic operator attribution", "expense-actor-ui").startsWith("Expense recorded"))
                assertEquals("local-owner", model.auditRecords().single { it.commandId == "expense-actor-ui" }.actorId)
            }
            activity = instrumentation.startActivitySync(Intent(context, ExpensesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as ExpensesActivity
            val strings = mutableListOf<String>()
            fun collect(view: View) {
                if (view is TextView) strings += view.text.toString()
                if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
            }
            collect(activity!!.findViewById(android.R.id.content))
            assertTrue(strings.any { it.contains("operator ID: local-owner") && it.contains("wages") })
            assertTrue(strings.any { it.contains("do not independently prove who performed the action") })
        } finally {
            activity?.let { instrumentation.runOnMainSync { it.finish() } }
            LocalSessionState.clear()
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun cashDrawerSessionAndReconciliationPersistAndRenderOnScreen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LocalSessionState.establish("Private Operator")
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("drawer_chai", "Drawer Chai", "Chai", 1500, true, false, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("drawer_chai", 5, "synthetic drawer test", "drawer-stock").contains("5 units"))
        assertTrue(model.startAuthenticatedStaffShift(5_000, "drawer-ui-open").contains("Shift started"))
        val openedShiftEvent = SqliteCounterPersistence(context).use { persistence -> persistence.loadPendingSyncEvents(100).single { it.commandId == "drawer-ui-open" } }
        assertTrue(openedShiftEvent.payloadJson!!.contains("\"sessionType\":\"staff_shift\""))
        assertTrue(openedShiftEvent.payloadJson!!.contains("\"openingCashPaise\":5000"))
        assertFalse(openedShiftEvent.payloadJson!!.contains("Private Operator"))
        val sale = model.quickSale(listOf("drawer_chai" to 1), "cash", commandId = "drawer-ui-sale")
        assertTrue(sale, sale.startsWith("Quick sale"))
        assertTrue(model.recordExpense("cleaning", 200, "cash", "soap", "drawer-ui-expense").startsWith("Expense recorded"))
        assertEquals(6_300L, model.expectedCashPaise("drawer-ui-open"))
        assertTrue(model.closeCashDrawer(6_000, "drawer-ui-close").contains("unresolved variance"))
        val closedShiftEvent = SqliteCounterPersistence(context).use { persistence -> persistence.loadPendingSyncEvents(100).single { it.commandId == "drawer-ui-close" } }
        assertTrue(closedShiftEvent.payloadJson!!.contains("\"closedAtEpochMs\":"))
        assertTrue(closedShiftEvent.payloadJson!!.contains("\"expectedCashPaise\":6300"))
        assertTrue(closedShiftEvent.payloadJson!!.contains("\"closingCashPaise\":6000"))
        assertFalse(closedShiftEvent.payloadJson!!.contains("Private Operator"))
        model.close()

        val reopened = CounterModel(SqliteCounterPersistence(context))
        assertNull(reopened.activeCashDrawer())
        assertEquals(6_300L, reopened.expectedCashPaise("drawer-ui-open"))
        assertEquals(6_000, reopened.cashDrawerHistory().single().closingCashPaise)
        assertTrue(reopened.auditEvents().any { it.contains("staff_shift.ended") })
        reopened.close()

        val activity = instrumentation.startActivitySync(Intent(context, CashRegisterActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val strings = mutableListOf<String>()
        fun collect(view: View) { if (view is TextView) strings += view.text.toString(); if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index)) }
        collect(activity.findViewById(android.R.id.content))
        assertTrue(strings.contains("Cash Register | CT-26"))
        assertTrue(strings.any { it.contains("expected ₹63.00") && it.contains("counted ₹60.00") && it.contains("variance -₹3.00") })
        instrumentation.runOnMainSync { activity.finish() }
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun denominationCashCountClosesDrawerWithoutChangingSalesOrStock() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("denom_chai", "Denomination Chai", "Chai", 1500, priceConfirmed = true)).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("denom_chai", 5, "synthetic denomination cash test", "denom-stock").contains("5 units"))
            assertTrue(model.openCashDrawer(100_000, "denom-drawer-open").contains("opened"))
            assertTrue(model.quickSale(listOf("denom_chai" to 1), "cash", commandId = "denom-cash-sale").startsWith("Quick sale"))
            assertEquals(101_500L, model.expectedCashPaise("denom-drawer-open"))
        }
        val before = SqliteCounterPersistence(context).use { it.load()!! }
        val activity = instrumentation.startActivitySync(Intent(context, CashRegisterActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun find(text: String? = null, hint: String? = null): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
                fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    val nodeText = node.text?.toString()
                    if ((text != null && nodeText?.startsWith(text, ignoreCase = true) == true) ||
                        (hint != null && (node.hintText?.toString() == hint || node.contentDescription?.toString() == hint))) return node
                    for (index in 0 until node.childCount) node.getChild(index)?.let { walk(it)?.let { found -> return found } }
                    return null
                }
                return walk(root)
            }
            fun await(text: String? = null, hint: String? = null): AccessibilityNodeInfo {
                repeat(100) {
                    find(text, hint)?.let { return it }
                    instrumentation.uiAutomation.rootInActiveWindow?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Cash count control not found: text=$text hint=$hint")
            }
            fun click(text: String) = assertTrue("Could not click $text", await(text = text).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            click("Count notes and coins, then close drawer")
            fun setCount(denomination: Int, quantity: String) {
                val field = await(hint = "Count ₹$denomination notes or coins")
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, quantity) }
                assertTrue("Could not enter count for ₹$denomination", field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            }
            setCount(500, "2")
            setCount(10, "1")
            setCount(5, "1")
            await(text = "Physical count total: ₹1015.00")
            await(text = "Expected cash: ₹1015.00 · difference: ₹0.00")
            click("Review count")
            await(text = "Counted ₹1015.00; expected ₹1015.00; difference ₹0.00.")
            click("Close drawer")

            var after: CounterSnapshot? = null
            repeat(50) {
                val saved = SqliteCounterPersistence(context).use { it.load() }
                if (saved?.cashDrawerSessions?.singleOrNull()?.closedAt != null) after = saved
                if (after == null) Thread.sleep(100)
            }
            assertNotNull("Denomination total should close the drawer through the audited operation", after)
            val closed = after!!
            assertEquals(101_500, closed.cashDrawerSessions.single().closingCashPaise)
            assertEquals(before.orders, closed.orders)
            assertEquals(before.paymentEntries, closed.paymentEntries)
            assertEquals(before.stock, closed.stock)
            assertEquals(before.stockMovements, closed.stockMovements)
            assertTrue(closed.auditEvents.any { it.contains("cash_drawer.closed") && it.contains("counted=101500p") })

            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            val closing = instrumentation.startActivitySync(
                Intent(context, DailyClosingActivity::class.java)
                    .putExtra(DailyClosingActivity.EXTRA_SESSION_ID, "denom-drawer-open")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            try {
                await(text = "Physical count: ₹1015.00")
                await(text = "Cash difference: ₹0.00 · matched")
                val reviewed = SqliteCounterPersistence(context).use { it.load()!! }
                assertEquals(closed.cashDrawerSessions, reviewed.cashDrawerSessions)
                assertEquals(closed.orders, reviewed.orders)
                assertEquals(closed.paymentEntries, reviewed.paymentEntries)
                assertEquals(closed.stockMovements, reviewed.stockMovements)
            } finally {
                instrumentation.runOnMainSync { closing.finish() }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun dailyClosingReviewShowsSessionTotalsAndKeepsCurrentExceptionsSeparate() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("closing_chai", "Closing Chai", "Chai", 1500, true, true, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("closing_chai", 5, "synthetic closing check", "closing-stock").contains("5 units"))
        assertTrue(model.openCashDrawer(5_000, "closing-open").contains("opened"))
        assertTrue(model.quickSale(listOf("closing_chai" to 1), "cash", commandId = "closing-cash-sale").startsWith("Quick sale"))
        assertTrue(model.recordExpense("cleaning", 200, "cash", "soap", "closing-expense").startsWith("Expense recorded"))
        assertTrue(model.quickSale(listOf("closing_chai" to 1), "upi_pending", commandId = "closing-upi").startsWith("Quick sale"))
        assertTrue(model.quickSale(listOf("closing_chai" to 1), "udhar", "closing-customer", "closing-credit-sale").startsWith("Quick sale"))
        assertTrue(model.apply("closing-open-order", ProposedCommand("create", null, "draft chai", "closing_chai", 1)).contains("Order #"))
        assertTrue(model.closeCashDrawer(6_000, "closing-close").contains("unresolved variance"))
        model.close()

        val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertNull(reopened.closingReview("closing-open"))
        val expectedBeforeReview = reopened.expectedCashPaise("closing-open")
        val paymentsBeforeReview = reopened.paymentHistory()
        val stockBeforeReview = reopened.stockMovements()
        val intent = Intent(context, DailyClosingActivity::class.java).putExtra(DailyClosingActivity.EXTRA_SESSION_ID, "closing-open").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val strings = mutableListOf<String>()
        fun collect(view: View) { if (view is TextView) strings += view.text.toString(); if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index)) }
        collect(activity.findViewById(android.R.id.content))
        assertTrue(strings.contains("Daily Closing | CT-28"))
        assertTrue(strings.any { it.contains("Cash sales recorded: ₹15.00") })
        assertTrue(strings.any { it.contains("Cash operating expenses: ₹2.00") })
        assertTrue(strings.any { it.contains("Expected cash: ₹63.00") })
        assertTrue(strings.any { it.contains("Physical count: ₹60.00") })
        assertTrue(strings.any { it.contains("Cash difference: -₹3.00 · unresolved") })
        assertTrue(strings.contains("Export this closed session as CSV"))
        assertTrue(strings.any { it.contains("Open orders: 1") })
        assertTrue(strings.any { it.contains("UPI pending: ₹15.00") })
        assertTrue(strings.any { it.contains("Customer credit outstanding: ₹15.00") })
        assertTrue(strings.contains("Review open orders | CT-08"))
        assertTrue(strings.contains("Review pending payments | CT-10"))
        assertTrue(strings.contains("Review customer credit | CT-23"))
        assertTrue(strings.any { it.contains("Review status: not acknowledged") })
        fun awaitClosingNode(text: String? = null, className: String? = null): AccessibilityNodeInfo {
            var labels = ""
            repeat(120) {
                val root = instrumentation.uiAutomation.rootInActiveWindow
                var found: AccessibilityNodeInfo? = null
                val seen = mutableListOf<String>()
                fun visit(node: AccessibilityNodeInfo) {
                    node.text?.toString()?.let(seen::add)
                    val matches = if (text != null) node.text?.toString()?.equals(text, ignoreCase = true) == true else node.className?.toString() == className
                    if (found == null && matches) found = node
                    for (index in 0 until node.childCount) node.getChild(index)?.let(::visit)
                }
                if (root != null) visit(root)
                labels = seen.joinToString(" | ")
                found?.let { return it }
                Thread.sleep(100)
            }
            throw AssertionError("Daily closing UI node not found: text=$text class=$className; UI=$labels")
        }
        fun awaitClosingHint(hint: String): AccessibilityNodeInfo {
            repeat(120) {
                val root = instrumentation.uiAutomation.rootInActiveWindow
                var found: AccessibilityNodeInfo? = null
                fun visit(node: AccessibilityNodeInfo?) {
                    if (node == null) return
                    if (node.className?.toString() == "android.widget.EditText" && node.hintText?.toString()?.startsWith(hint, ignoreCase = true) == true) found = node
                    for (index in 0 until node.childCount) visit(node.getChild(index))
                }
                visit(root)
                found?.let { return it }
                Thread.sleep(100)
            }
            throw AssertionError("Daily closing input not found for hint=$hint")
        }
        fun verifyFollowUpNavigation(buttonText: String, destinationTitle: String) {
            assertTrue("$buttonText should open its related workflow", awaitClosingNode(text = buttonText).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            awaitClosingNode(text = destinationTitle)
            instrumentation.uiAutomation.executeShellCommand("input keyevent 4").close()
            awaitClosingNode(text = buttonText)
        }
        verifyFollowUpNavigation("Review open orders | CT-08", "Live Orders")
        verifyFollowUpNavigation("Review pending payments | CT-10", "Payments · CT-10")
        verifyFollowUpNavigation("Review customer credit | CT-23", "Customers & Udhar Ledger · CT-21/23")
        fun setClosingText(node: AccessibilityNodeInfo, value: String) {
            assertTrue("Daily closing field should accept text", node.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue("Daily closing field text should update", node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
            }))
        }
        assertTrue(awaitClosingNode(text = "Acknowledge review and note follow-up").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        assertTrue(awaitClosingNode(className = "android.widget.EditText").performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Recount float tomorrow")
        }))
        assertTrue(awaitClosingNode(text = "Acknowledge").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        var savedReview: CashClosingReview? = null
        repeat(60) {
            savedReview = SqliteCounterPersistence(context).use { it.load()?.cashClosingReviews?.singleOrNull() }
            if (savedReview?.note == "Recount float tomorrow") return@repeat
            Thread.sleep(100)
        }
        assertEquals("Recount float tomorrow", savedReview?.note)
        val afterReview = CounterModel(SqliteCounterPersistence(context))
        assertEquals(expectedBeforeReview, afterReview.expectedCashPaise("closing-open"))
        assertEquals(paymentsBeforeReview, afterReview.paymentHistory())
        assertEquals(stockBeforeReview, afterReview.stockMovements())
        afterReview.close()

        val beforeEstimate = SqliteCounterPersistence(context).use { it.load()!! }
        assertTrue(awaitClosingNode(text = "Record unitemized sales estimate").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        setClosingText(awaitClosingHint("Unitemized estimate in rupees"), "8.75")
        setClosingText(awaitClosingHint("Reason for estimate"), "Rush counter estimate")
        assertTrue(awaitClosingNode(text = "Review estimate").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        assertTrue(awaitClosingNode(text = "Save estimate only").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        var estimateRendered = false
        var estimateUi = ""
        for (attempt in 0 until 100) {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            fun visit(node: AccessibilityNodeInfo?) {
                if (node == null) return
                val text = node.text?.toString().orEmpty()
                if (text.isNotEmpty()) estimateUi += "$text | "
                if (text.contains("ESTIMATED") && text.contains("8.75")) estimateRendered = true
                for (index in 0 until node.childCount) visit(node.getChild(index))
            }
            estimateUi = ""
            visit(root)
            if (estimateRendered) break
            Thread.sleep(100)
        }
        assertTrue("Saved estimate should render with an explicit classification; UI=$estimateUi", estimateRendered)
        val afterEstimate = SqliteCounterPersistence(context).use { it.load()!! }
        assertEquals("An estimate must not rewrite the order ledger", beforeEstimate.orders, afterEstimate.orders)
        assertEquals("An estimate must not change stock", beforeEstimate.stock, afterEstimate.stock)
        assertEquals("An estimate must not create a stock movement", beforeEstimate.stockMovements, afterEstimate.stockMovements)
        assertEquals("An estimate must not create a payment", beforeEstimate.paymentEntries, afterEstimate.paymentEntries)
        assertEquals("An estimate must not change expenses", beforeEstimate.expenses, afterEstimate.expenses)
        assertEquals("An estimate must not change the counted drawer", beforeEstimate.cashDrawerSessions, afterEstimate.cashDrawerSessions)
        assertTrue(afterEstimate.auditEvents.any { it.contains("busy_counter.estimate classification=estimated amount=875p reason=Rush counter estimate") })
        val estimateModel = CounterModel(SqliteCounterPersistence(context))
        val estimateAudit = estimateModel.auditRecords().single { it.event.contains("busy_counter.estimate classification=estimated ") }
        assertEquals(listOf(UnitemizedSalesEstimate(estimateAudit.commandId, 875, "Rush counter estimate", estimateAudit.createdAtEpochMs)), estimateModel.unitemizedSalesEstimates())
        assertEquals(reopened.localBusinessSummary(), estimateModel.localBusinessSummary())
        assertEquals(expectedBeforeReview, estimateModel.expectedCashPaise("closing-open"))
        estimateModel.close()
        val ordersBeforeCsv = afterEstimate.orders
        assertTrue(awaitClosingNode(text = "Export this closed session as CSV").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        awaitClosingNode(text = "Save")
        val filename = "ct28-closing-${System.currentTimeMillis()}.csv"
        assertTrue(awaitClosingNode(className = "android.widget.EditText").performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, filename)
        }))
        assertTrue(awaitClosingNode(text = "Save").performAction(AccessibilityNodeInfo.ACTION_CLICK))
        awaitClosingNode(text = "Closing-session CSV saved. Staff names, handover notes, and customer details were not exported.")
        val afterCsv = SqliteCounterPersistence(context).use { it.load()!! }
        assertEquals("Exporting a closing report must not mutate orders", ordersBeforeCsv, afterCsv.orders)
        assertEquals(beforeEstimate.paymentEntries, afterCsv.paymentEntries)
        assertEquals(beforeEstimate.stockMovements, afterCsv.stockMovements)
        instrumentation.runOnMainSync { activity.finish() }
        reopened.close()
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun dailyClosingOpensReportForSelectedSessionCloseDate() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("session_report_tea", "Session Report Tea", "Tea", 1500, true, true, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("session_report_tea", 5, "synthetic date report", "session-report-stock").contains("5 units"))
        assertTrue(model.openCashDrawer(0, "session-report-open").contains("opened"))
        assertTrue(model.quickSale(listOf("session_report_tea" to 1), "cash", commandId = "session-report-cash").startsWith("Quick sale"))
        assertTrue(model.quickSale(listOf("session_report_tea" to 1), "upi_pending", commandId = "session-report-upi").startsWith("Quick sale"))
        assertTrue(model.recordExpense("cleaning", 200, "cash", "synthetic soap", "session-report-expense").startsWith("Expense recorded"))
        assertTrue(model.closeCashDrawer(1300, "session-report-close").contains("closed"))
        val closedAt = model.closedCashDrawerHistory().single().closedAt!!
        val expectedDate = java.time.Instant.ofEpochMilli(closedAt).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        model.close()

        val closing = instrumentation.startActivitySync(Intent(context, DailyClosingActivity::class.java)
            .putExtra(DailyClosingActivity.EXTRA_SESSION_ID, "session-report-open")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun findText(target: String): AccessibilityNodeInfo? {
            val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
            var found: AccessibilityNodeInfo? = null
            fun visit(node: AccessibilityNodeInfo?) {
                if (node == null) return
                if (node.text?.toString()?.contains(target, ignoreCase = true) == true) found = node
                for (index in 0 until node.childCount) visit(node.getChild(index))
            }
            visit(root)
            return found
        }
        try {
            var dateSummaryVisible = false
            repeat(100) {
                val summary = findText("Recorded sales net of refunds: ₹30.00")
                if (summary != null) dateSummaryVisible = true
                if (dateSummaryVisible) return@repeat
                Thread.sleep(100)
            }
            assertTrue("CT-28 should show the date-scoped net sale summary separately from drawer cash", dateSummaryVisible)
            assertNotNull("Staff-declared cash collections should be labeled", findText("Cash collections on this date: ₹15.00 · staff-declared"))
            assertNotNull("Pending UPI should remain unverified", findText("UPI due on orders created on this date: ₹15.00 · unverified"))
            assertNotNull("Device-date expenses should be shown separately", findText("Expenses recorded on this date: ₹2.00"))
            var route: AccessibilityNodeInfo? = null
            repeat(100) {
                route = findText("device-date report for session close")
                if (route != null) return@repeat
                Thread.sleep(100)
            }
            val visibleAtClosing = mutableListOf<String>()
            fun collectVisible(node: AccessibilityNodeInfo?) {
                if (node == null) return
                node.text?.toString()?.let(visibleAtClosing::add)
                for (index in 0 until node.childCount) collectVisible(node.getChild(index))
            }
            collectVisible(instrumentation.uiAutomation.rootInActiveWindow)
            assertNotNull("Closed session should link to its close-date report; visible=${visibleAtClosing.joinToString(" | ")}", route)
            assertTrue(route!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            var reportDateVisible = false
            repeat(120) {
                val root = instrumentation.uiAutomation.rootInActiveWindow
                var texts = mutableListOf<String>()
                fun collect(node: AccessibilityNodeInfo?) {
                    if (node == null) return
                    node.text?.toString()?.let(texts::add)
                    for (index in 0 until node.childCount) collect(node.getChild(index))
                }
                collect(root)
                reportDateVisible = texts.any { it.contains("Selected business date: $expectedDate") }
                if (reportDateVisible) return@repeat
                Thread.sleep(100)
            }
            assertTrue("CT-29 should open for the session's local close date $expectedDate", reportDateVisible)
            assertTrue("Report date navigation must not mutate business records", SqliteCounterPersistence(context).use { db ->
                db.load()!!.cashDrawerSessions.single { it.sessionId == "session-report-open" }.closedAt == closedAt
            })
        } finally {
            instrumentation.runOnMainSync { closing.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun supplierReturnStockPayableAndAuditSurviveEncryptedDatabaseReopen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("tea_packet", "Tea Packet", "Tea", 2500, true, false, true)).startsWith("Product saved"))
        assertTrue(model.saveSupplier("dealer_1", "Local Tea Dealer", "return-supplier").startsWith("Supplier saved"))
        assertTrue(model.confirmOpeningStock("tea_packet", 0, "count before receipt", "return-opening").contains("0 units"))
        assertTrue(model.receivePurchase("dealer_1", mapOf("tea_packet" to 10), mapOf("tea_packet" to 500), "return-receipt").contains("Received 1 product lines"))
        assertTrue(model.returnPurchase("dealer_1", "return-receipt", mapOf("tea_packet" to 1), "damaged sealed pack", "return-event").contains("Purchase return recorded"))
        model.close()

        val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(9, reopened.stockLevels()["tea_packet"])
        assertEquals(4500L, reopened.supplierPayablePaise("dealer_1"))
        assertEquals(1, reopened.purchaseReturnHistory().size)
        assertEquals(-1, reopened.stockMovements().single { it.reason == "purchase_return" }.quantityDelta)
        assertTrue(reopened.auditEvents().any { it.contains("purchase.returned") })
        assertEquals("Duplicate command ignored.", reopened.returnPurchase("dealer_1", "return-receipt", mapOf("tea_packet" to 1), "damaged sealed pack", "return-event"))
        reopened.close()
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun schemaV21AddsSupplierInvoiceReferenceWithoutChangingExistingReceiptFinancials() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        var model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("invoice_migration_tea", "Invoice Migration Tea", "Pantry", 1000, true, false, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("invoice_migration_tea", 2, "schema v21 fixture", "invoice-v21-opening").contains("2 units"))
        assertTrue(model.saveSupplier("invoice_migration_dealer", "Invoice Migration Dealer", "invoice-v21-supplier").startsWith("Supplier saved"))
        assertTrue(model.receivePurchase("invoice_migration_dealer", mapOf("invoice_migration_tea" to 1), mapOf("invoice_migration_tea" to 500), "invoice-v21-receipt").startsWith("Received"))
        model.close()

        val legacy = SqliteCounterPersistence(context)
        legacy.writableDatabase.execSQL("ALTER TABLE purchase_receipts DROP COLUMN supplier_invoice_reference")
        legacy.writableDatabase.version = 21
        legacy.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(34, SqliteCounterPersistence.DATABASE_VERSION)
        assertEquals(1, model.purchaseHistory().size)
        assertEquals(null, model.purchaseHistory().single().supplierInvoiceReference)
        assertEquals(3, model.stockLevels()["invoice_migration_tea"])
        assertEquals(500L, model.supplierPayablePaise("invoice_migration_dealer"))
        assertTrue(model.receivePurchase("invoice_migration_dealer", mapOf("invoice_migration_tea" to 1), mapOf("invoice_migration_tea" to 500), "invoice-v22-receipt", supplierInvoiceReference = "TAX-INV-22").startsWith("Received"))
        model.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals("TAX-INV-22", model.purchaseHistory().single { it.receiptId == "invoice-v22-receipt" }.supplierInvoiceReference)
        assertEquals(4, model.stockLevels()["invoice_migration_tea"])
        assertEquals(1000L, model.supplierPayablePaise("invoice_migration_dealer"))
        model.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun schemaV27AddsOpaqueProcurementSyncIdsWithoutChangingLocalRecords() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        var model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("sync_migration_tea", "Private Tea", "Pantry", 1000, true, false, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("sync_migration_tea", 3, "synthetic sync identity fixture", "sync-id-stock").contains("3 units"))
        assertTrue(model.saveSupplier("local_supplier_777", "Private Supplier Name", "sync-id-supplier", "+919876543210").startsWith("Supplier saved"))
        assertTrue(model.saveCustomerProfile(CustomerProfile("local_customer_777", "Private Customer Name", "+919812345678", true)).contains("profile saved"))
        assertTrue(model.quickSaleSplit(listOf("sync_migration_tea" to 1), 500, "local_customer_777", "customer-credit-command").startsWith("Quick sale"))
        assertTrue(model.repayCredit("local_customer_777", 300, "customer-repayment-command").contains("allocated"))
        assertTrue(model.receivePurchase("local_supplier_777", mapOf("sync_migration_tea" to 2), mapOf("sync_migration_tea" to 500), "sync-id-receipt", supplierInvoiceReference = "PRIVATE-INV-1").startsWith("Received"))
        assertTrue(model.recordSupplierPayment("local_supplier_777", 200, "cash", "sync-id-payment").contains("Staff-declared cash payment"))
        val receiptId = model.purchaseHistory().single().receiptId
        val returnResult = model.returnPurchase("local_supplier_777", receiptId, mapOf("sync_migration_tea" to 1), "damaged sealed pack", "sync-id-return")
        assertTrue(returnResult, returnResult.contains("return recorded", ignoreCase = true))
        val expectedStock = model.stockLevels()["sync_migration_tea"]
        val expectedPayable = model.supplierPayablePaise("local_supplier_777")
        model.close()

        val legacy = SqliteCounterPersistence(context)
        listOf("suppliers", "purchase_receipts", "supplier_payments", "purchase_returns").forEach { table ->
            legacy.writableDatabase.execSQL("DROP INDEX IF EXISTS ${table}_sync_id_unique")
            legacy.writableDatabase.execSQL("ALTER TABLE $table DROP COLUMN sync_id")
        }
        legacy.writableDatabase.execSQL("DROP INDEX IF EXISTS customer_credit_sync_id_unique")
        legacy.writableDatabase.execSQL("DROP INDEX IF EXISTS credit_repayments_sync_id_unique")
        legacy.writableDatabase.execSQL("DROP INDEX IF EXISTS payment_entries_sync_id_unique")
        legacy.writableDatabase.execSQL("ALTER TABLE customer_credit DROP COLUMN sync_id")
        legacy.writableDatabase.execSQL("ALTER TABLE credit_repayments DROP COLUMN sync_id")
        legacy.writableDatabase.execSQL("ALTER TABLE payment_entries DROP COLUMN sync_id")
        legacy.writableDatabase.execSQL("DROP TABLE customer_sync_identities")
        legacy.writableDatabase.version = 27
        legacy.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        val uuid = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE)
        assertTrue(uuid.matches(model.suppliers().single().syncId))
        assertTrue(uuid.matches(model.purchaseHistory().single().syncId))
        assertTrue(uuid.matches(model.supplierPaymentHistory().single().syncId))
        assertTrue(uuid.matches(model.purchaseReturnHistory().single().syncId))
        assertEquals("Private Supplier Name", model.suppliers().single().name)
        assertEquals("PRIVATE-INV-1", model.purchaseHistory().single().supplierInvoiceReference)
        assertEquals(expectedStock, model.stockLevels()["sync_migration_tea"])
        assertEquals(expectedPayable, model.supplierPayablePaise("local_supplier_777"))
        model.close()
        val upgraded = SqliteCounterPersistence(context)
        assertEquals(34, upgraded.readableDatabase.version)
        val migrated = upgraded.load()!!
        assertTrue(uuid.matches(migrated.customerCredits.single().syncId))
        assertTrue(uuid.matches(migrated.creditRepayments.single().syncId))
        assertTrue(migrated.paymentEntries.all { uuid.matches(it.syncId) })
        assertTrue(uuid.matches(migrated.customerSyncIdentities.getValue("local_customer_777")))
        assertEquals(300, migrated.customerCredits.single().repaidPaise)
        assertTrue(migrated.customerSyncIdentities.values.toSet().size == migrated.customerSyncIdentities.size)
        upgraded.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun schemaV20PurchaseOrderMigrationPreservesReceiptsAndSupportsPartialDelivery() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        var model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("tea_order_migration", "Tea Order Migration", "Pantry", 1500, true, true, true)).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("tea_order_migration", 3, "schema v20 purchase order fixture", "po-v20-opening").contains("3 units"))
        assertTrue(model.saveSupplier("po_migration_supplier", "Migration Tea Dealer", "po-v20-supplier").startsWith("Supplier saved"))
        assertTrue(model.receivePurchase("po_migration_supplier", mapOf("tea_order_migration" to 1), mapOf("tea_order_migration" to 500), "po-v20-existing-receipt").startsWith("Received"))
        model.close()

        val simulatedV20 = SqliteCounterPersistence(context)
        val oldDatabase = simulatedV20.writableDatabase
        oldDatabase.execSQL("DROP TABLE purchase_order_draft_lines")
        oldDatabase.execSQL("DROP TABLE purchase_order_drafts")
        oldDatabase.execSQL("ALTER TABLE purchase_receipts DROP COLUMN purchase_order_id")
        oldDatabase.version = 20
        simulatedV20.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(34, SqliteCounterPersistence.DATABASE_VERSION)
        assertEquals(4, model.stockLevels()["tea_order_migration"])
        assertEquals(500L, model.supplierPayablePaise("po_migration_supplier"))
        assertEquals(1, model.purchaseHistory().size)
        assertTrue(model.createPurchaseOrderDraft("po_migration_supplier", mapOf("tea_order_migration" to 5), mapOf("tea_order_migration" to 1000), "po-v21-order", "po-v21-create").contains("draft"))
        assertEquals(4, model.stockLevels()["tea_order_migration"])
        assertEquals(500L, model.supplierPayablePaise("po_migration_supplier"))
        assertTrue(model.markPurchaseOrderSent("po-v21-order", 0, "po-v21-send").contains("marked sent"))
        assertTrue(model.receivePurchaseOrder("po-v21-order", mapOf("tea_order_migration" to 2), "po-v21-partial").startsWith("Received"))
        model.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        val restoredOrder = model.purchaseOrderDrafts().single()
        assertEquals("PARTIALLY RECEIVED", model.purchaseOrderState(restoredOrder))
        assertEquals(6, model.stockLevels()["tea_order_migration"])
        assertEquals(2500L, model.supplierPayablePaise("po_migration_supplier"))
        assertTrue(model.receivePurchaseOrder("po-v21-order", mapOf("tea_order_migration" to 3), "po-v21-final").startsWith("Received"))
        assertEquals("RECEIVED", model.purchaseOrderState(model.purchaseOrderDrafts().single()))
        assertEquals(9, model.stockLevels()["tea_order_migration"])
        assertEquals(5500L, model.supplierPayablePaise("po_migration_supplier"))
        model.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun schemaV22SupplierContactMigrationPreservesLedgerAndPersistsOptionalPhone() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        var model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("supplier_contact_tea", "Supplier Contact Tea", "Pantry", 1000, true, false, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("supplier_contact_tea", 0, "supplier contact migration", "supplier-contact-stock").contains("0 units"))
        assertTrue(model.saveSupplier("supplier_contact_dealer", "Supplier Contact Dealer", "supplier-contact-create").startsWith("Supplier saved"))
        assertTrue(model.receivePurchase("supplier_contact_dealer", mapOf("supplier_contact_tea" to 2), mapOf("supplier_contact_tea" to 500), "supplier-contact-receipt").startsWith("Received"))
        model.close()

        val schema22 = SqliteCounterPersistence(context)
        schema22.writableDatabase.execSQL("ALTER TABLE suppliers DROP COLUMN phone")
        schema22.writableDatabase.version = 22
        schema22.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(null, model.suppliers().single().phone)
        assertEquals(2, model.stockLevels()["supplier_contact_tea"])
        assertEquals(1000L, model.supplierPayablePaise("supplier_contact_dealer"))
        assertTrue(model.saveSupplier("supplier_contact_dealer", "Supplier Contact Dealer", "supplier-contact-update", "+91 98765-43210").startsWith("Supplier saved"))
        model.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals("+91 98765-43210", model.suppliers().single().phone)
        assertEquals(1, model.purchaseHistory().size)
        assertEquals(2, model.stockLevels()["supplier_contact_tea"])
        assertEquals(1000L, model.supplierPayablePaise("supplier_contact_dealer"))
        assertTrue(model.auditEvents().any { it.contains("supplier.saved") && it.contains("contact=set") && !it.contains("98765") })
        assertTrue(model.saveSupplier("supplier_contact_dealer", "Supplier Contact Dealer", "supplier-contact-invalid", "12").contains("valid supplier phone"))
        assertTrue(model.saveSupplier("supplier_contact_dealer", "Supplier Contact Dealer", "supplier-contact-clear", "").startsWith("Supplier saved"))
        model.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(null, model.suppliers().single().phone)
        assertEquals(1000L, model.supplierPayablePaise("supplier_contact_dealer"))
        assertTrue(model.auditEvents().any { it.contains("supplier-contact-clear") && it.contains("contact=none") })
        model.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun customerCreditScreenShowsPersistedBalanceAndRepaymentEvents() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("credit_tea", "Credit Tea", "Chai", 1500, true, true, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("credit_tea", 5, "synthetic credit test count", "credit-stock").contains("5 units"))
        assertTrue(model.quickSale(listOf("credit_tea" to 2), "udhar", "customer-demo", "credit-sale").startsWith("Quick sale"))
        model.close()
        val repaymentModel = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(repaymentModel.repayCredit("customer-demo", 1000, "credit-repayment").startsWith("Repayment"))
        repaymentModel.close()

        val activity = instrumentation.startActivitySync(Intent(context, CustomerCreditActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            val strings = mutableListOf<String>()
            fun collect(view: View) {
                if (view is TextView) strings += view.text.toString()
                if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
            }
            collect(activity.findViewById(android.R.id.content))
            assertTrue(strings.contains("customer-demo"))
            assertTrue(strings.any { it.contains("Outstanding credit:") && it.contains("20.00") })
            assertTrue(strings.any { it.contains("Oldest open credit:") && it.contains("since order (device clock)") && it.contains("No due date is recorded") })
            assertTrue(strings.any { it.contains("customer_repayment") && it.contains("10.00") && it.contains("staff_declared") })

            val automation = instrumentation.uiAutomation
            fun findNode(textPrefix: String? = null, hintPrefix: String? = null): AccessibilityNodeInfo {
                repeat(100) {
                    var found: AccessibilityNodeInfo? = null
                    fun walk(node: AccessibilityNodeInfo) {
                        val text = node.text?.toString().orEmpty()
                        val hint = node.hintText?.toString().orEmpty()
                        if (found == null && ((textPrefix != null && text.startsWith(textPrefix, ignoreCase = true)) ||
                                (hintPrefix != null && hint.startsWith(hintPrefix, ignoreCase = true)))) found = node
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::walk)
                    }
                    val root = automation.rootInActiveWindow
                    root?.let(::walk)
                    found?.let { return it }
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Customer repayment UI element not found: text=$textPrefix hint=$hintPrefix")
            }
            assertTrue(findNode(textPrefix = "Record repayment").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(findNode(textPrefix = "Cash (staff-declared)").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val amountField = findNode(hintPrefix = "Cash amount in rupees")
            assertTrue("Repayment amount editor should accept focus", amountField.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.waitForIdleSync()
            assertTrue(amountField.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "5.00")
            }))
            assertEquals("5.00", findNode(textPrefix = "5.00").text?.toString())
            assertTrue(findNode(textPrefix = "Record repayment").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            instrumentation.waitForIdleSync()
            strings.clear()
            instrumentation.runOnMainSync { collect(activity.findViewById(android.R.id.content)) }
            assertTrue("The UI should confirm a repayment result; visible text=${strings.joinToString(" | ")}", strings.any { it.contains("Repayment") && it.contains("5.00 allocated") })

            val afterUiRepayment = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            assertEquals(1500, afterUiRepayment.creditBalance("customer-demo"))
            val repayments = afterUiRepayment.paymentHistory().filter { it.customerId == "customer-demo" && it.kind == "customer_repayment" }
            assertEquals(2, repayments.size)
            assertTrue(repayments.any { it.amountPaise == 500 && it.status == "staff_declared" && it.method == "cash" })
            afterUiRepayment.close()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase("chai_tapri_counter.db")
        }
    }

    @Test fun inventoryMovementHistoryIsSearchableAndReadOnly() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("movement_filter_tea", "Movement Filter Tea", "Tea", 1000, true, false, true)).startsWith("Product saved"))
            assertTrue(model.saveProduct(TapriProduct("movement_filter_sugar", "Movement Filter Sugar", "Grocery", 500, true, false, true)).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("movement_filter_tea", 5, "movement history fixture", "movement-filter-tea-stock").startsWith("Opening stock confirmed"))
            assertTrue(model.confirmOpeningStock("movement_filter_sugar", 3, "movement history fixture", "movement-filter-sugar-stock").startsWith("Opening stock confirmed"))
            assertTrue(model.quickSale(listOf("movement_filter_tea" to 1), "cash", commandId = "movement-filter-sale").startsWith("Quick sale"))
        }
        val before = SqliteCounterPersistence(context).use { it.load() ?: error("Synthetic inventory ledger missing") }
        LocalSessionState.establish("Synthetic Owner")
        val monitor = instrumentation.addMonitor(StockMovementHistoryActivity::class.java.name, null, false)
        val inventory = instrumentation.startActivitySync(Intent(context, InventoryOverviewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var history: StockMovementHistoryActivity? = null
        try {
            fun findNode(textPrefix: String? = null, hintPart: String? = null): AccessibilityNodeInfo {
                var labels = ""
                repeat(100) {
                    var found: AccessibilityNodeInfo? = null
                    val observed = mutableListOf<String>()
                    fun walk(node: AccessibilityNodeInfo) {
                        val text = node.text?.toString().orEmpty()
                        val hint = node.hintText?.toString().orEmpty()
                        if (text.isNotEmpty()) observed += text
                        if (hint.isNotEmpty()) observed += "hint:$hint"
                        if (found == null && ((textPrefix != null && text.startsWith(textPrefix, true)) ||
                                (hintPart != null && hint.contains(hintPart, true)))) found = node
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::walk)
                    }
                    instrumentation.uiAutomation.rootInActiveWindow?.let(::walk)
                    labels = observed.joinToString(" | ")
                    found?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Inventory movement UI node not found: text=$textPrefix hint=$hintPart; UI=$labels")
            }
            assertTrue(findNode(textPrefix = "Search full movement history").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            history = instrumentation.waitForMonitorWithTimeout(monitor, 5_000) as? StockMovementHistoryActivity
            assertNotNull("Inventory should open the movement history", history)
            val search = findNode(hintPart = "Search product, reason, order or movement ID")
            assertTrue(search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "quick_sale")
            }))
            Thread.sleep(300)
            val visible = mutableListOf<String>()
            instrumentation.runOnMainSync {
                fun collect(view: View) {
                    if (view is TextView) visible += view.text.toString()
                    if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
                }
                collect(requireNotNull(history).findViewById(android.R.id.content))
            }
            assertTrue(visible.any { it == "Showing 1 of 3 recorded movements" })
            assertTrue(visible.any { it.contains("Movement Filter Tea") })
            assertTrue(visible.any { it.contains("quick_sale") })
            assertFalse(visible.any { it.contains("Movement Filter Sugar") })
            val after = SqliteCounterPersistence(context).use { it.load() ?: error("Inventory history removed the ledger") }
            assertEquals("Movement history and filters are read-only", before, after)
        } finally {
            instrumentation.removeMonitor(monitor)
            instrumentation.runOnMainSync { history?.finish(); inventory.finish() }
            LocalSessionState.clear()
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun inventoryOverviewShowsOnlyConfirmedStockBelowOwnerThreshold() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("inventory_low_tea", "Low Tea", "Chai", 1000, true, false, true, reorderThreshold = 3)).startsWith("Product saved"))
            assertTrue(model.saveProduct(TapriProduct("inventory_uncounted_coffee", "Uncounted Coffee", "Coffee", 1500, true, false, true, reorderThreshold = 2)).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("inventory_low_tea", 2, "synthetic threshold fixture", "inventory-low-stock-confirmed").startsWith("Opening stock confirmed"))
        }
        val before = SqliteCounterPersistence(context).use { it.load() ?: error("Synthetic inventory snapshot missing") }
        LocalSessionState.establish("Synthetic Inventory Owner")
        val activity = instrumentation.startActivitySync(Intent(context, InventoryOverviewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            val visible = mutableListOf<String>()
            repeat(40) {
                visible.clear()
                instrumentation.runOnMainSync {
                    fun collect(view: View) {
                        if (view is TextView) visible += view.text.toString()
                        if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
                    }
                    collect(activity.findViewById(android.R.id.content))
                }
                if (visible.any { it.contains("Low Tea: 2 units on hand") }) return@repeat
                Thread.sleep(100)
            }
            assertTrue("Inventory should show a low-stock section", visible.any { it == "Low-stock alerts" })
            assertTrue("Inventory should show the confirmed stock alert: $visible", visible.any { it.contains("Low Tea: 2 units on hand") && it.contains("alert at 3 or fewer") })
            assertTrue("Inventory must disclose that uncounted thresholded products are not evaluated", visible.any { it.contains("not evaluated until a physical count is confirmed") })
            assertFalse("Unconfirmed quantity must not be shown as a low-stock alert", visible.any { it.contains("Uncounted Coffee") && it.contains("Low stock") })
            val after = SqliteCounterPersistence(context).use { it.load() ?: error("Inventory screen removed data") }
            assertEquals("Inventory overview is read-only", before, after)
        } finally {
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.clear() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun schemaV30UpgradeAddsProductUnitWithoutChangingLedgerOrStock() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic unit migration owner")
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("unit_migration_tea", "Unit Migration Tea", "Tea", 1500, priceConfirmed = true, unitLabel = "cup")).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("unit_migration_tea", 6, "migration baseline", "unit-migration-stock").contains("6 cup"))
            assertTrue(model.quickSale(listOf("unit_migration_tea" to 1), "cash", commandId = "unit-migration-sale").startsWith("Quick sale"))
        }
        val legacy = SqliteCounterPersistence(context)
        legacy.writableDatabase.execSQL("ALTER TABLE product_catalog DROP COLUMN unit_label")
        legacy.writableDatabase.version = 30
        legacy.close()

        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { restored ->
            assertEquals(SqliteCounterPersistence.DATABASE_VERSION, SqliteCounterPersistence(context).use { it.readableDatabase.version })
            assertEquals("units", restored.products().single { it.productId == "unit_migration_tea" }.unitLabel)
            assertEquals(5, restored.stockLevels()["unit_migration_tea"])
            assertEquals(1, restored.allOrders().count { it.salePosted })
            assertEquals(1500, restored.allOrders().single { it.salePosted }.salePaise)
            val migratedProduct = restored.products().single { it.productId == "unit_migration_tea" }
            assertTrue(restored.saveProduct(migratedProduct.copy(unitLabel = "cup")).contains("unit cannot change"))
        }
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { reopened ->
            assertEquals("units", reopened.products().single { it.productId == "unit_migration_tea" }.unitLabel)
            assertEquals(5, reopened.stockLevels()["unit_migration_tea"])
            assertEquals(1500, reopened.allOrders().single { it.salePosted }.salePaise)
        }
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun schemaV33AddsPurchaseConversionAndReceiptConvertsToBaseUnitsAcrossEncryptedReopen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic purchase unit migration owner")
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("unit_conversion_water", "Water Bottle", "Drinks", 2000,
                priceConfirmed = true, unitLabel = "bottle")).startsWith("Product saved"))
        }
        SqliteCounterPersistence(context).use { legacy ->
            legacy.writableDatabase.execSQL("ALTER TABLE product_catalog DROP COLUMN purchase_unit_label")
            legacy.writableDatabase.execSQL("ALTER TABLE product_catalog DROP COLUMN base_units_per_purchase_unit")
            legacy.writableDatabase.version = 33
        }
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { migrated ->
            var product = migrated.products().single { it.productId == "unit_conversion_water" }
            assertEquals("bottle", product.purchaseUnitLabel)
            assertEquals(1, product.baseUnitsPerPurchaseUnit)
            assertTrue(migrated.saveProduct(product.copy(purchaseUnitLabel = "crate", baseUnitsPerPurchaseUnit = 12)).startsWith("Product saved"))
            assertTrue(migrated.confirmOpeningStock(product.productId, 5, "counted bottles", "conversion-opening").startsWith("Opening stock"))
            assertTrue(migrated.saveSupplier("unit_conversion_dealer", "Water Dealer", "conversion-supplier").startsWith("Supplier saved"))
            assertTrue(migrated.receivePurchaseInPurchaseUnits("unit_conversion_dealer", mapOf(product.productId to 2), mapOf(product.productId to 125), "conversion-receipt").startsWith("Received"))
        }
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { reopened ->
            val product = reopened.products().single { it.productId == "unit_conversion_water" }
            assertEquals("crate", product.purchaseUnitLabel)
            assertEquals(12, product.baseUnitsPerPurchaseUnit)
            assertEquals("bottle", product.unitLabel)
            assertEquals(29, reopened.stockLevels()[product.productId])
            assertEquals(3000L, reopened.supplierPayablePaise("unit_conversion_dealer"))
            assertEquals(24, reopened.stockMovements().single { it.reason == "purchase_receipt" }.quantityDelta)
            assertTrue(reopened.auditEvents().any { it.contains("purchase_units=unit_conversion_water:2:crate:12:24:bottle") })
            CounterSnapshotIntegrity.requireConsistent(SqliteCounterPersistence(context).use { it.load()!! })
        }
        LocalSessionState.clear()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun directProcurementScreenConvertsConfiguredCratesToBottleStock() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic pack conversion UI owner")
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("ui_crate_water", "UI Crate Water", "Drinks", 2000,
                priceConfirmed = true, unitLabel = "bottle", purchaseUnitLabel = "crate", baseUnitsPerPurchaseUnit = 12)).startsWith("Product saved"))
            assertTrue(model.saveProduct(TapriProduct("ui_box_soda", "UI Box Soda", "Drinks", 2500,
                priceConfirmed = true, unitLabel = "pack", purchaseUnitLabel = "box", baseUnitsPerPurchaseUnit = 6)).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("ui_crate_water", 5, "counted bottles", "ui-crate-opening").startsWith("Opening stock"))
            assertTrue(model.confirmOpeningStock("ui_box_soda", 3, "counted packs", "ui-box-opening").startsWith("Opening stock"))
            assertTrue(model.saveSupplier("ui_crate_dealer", "UI Crate Dealer", "ui-crate-supplier").startsWith("Supplier saved"))
        }
        val activity = instrumentation.startActivitySync(Intent(context, ProcurementActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun findNode(prefix: String? = null, hint: String? = null): AccessibilityNodeInfo {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    var found: AccessibilityNodeInfo? = null
                    fun visit(node: AccessibilityNodeInfo) {
                        if ((prefix != null && node.text?.toString()?.startsWith(prefix, true) == true) ||
                            (hint != null && node.hintText?.toString()?.contains(hint, true) == true)) found = found ?: node
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::visit)
                    }
                    if (root != null) visit(root)
                    found?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Procurement control not found: prefix=$prefix hint=$hint")
            }
            fun click(prefix: String) {
                val node = findNode(prefix = prefix)
                var target: AccessibilityNodeInfo? = node
                while (target != null) {
                    if (target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                    target = target.parent
                }
                throw AssertionError("Procurement control is not clickable: $prefix")
            }
            fun setField(hint: String, value: String) {
                val node = findNode(hint = hint)
                assertTrue("Could not fill field with hint '$hint'", node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }))
            }

            click("Record direct stock receipt")
            click("Coffee")
            click("UI Crate Water")
            assertTrue(findNode(prefix = "1 crate = 12 bottle").text.contains("stock is recorded in bottle"))
            setField("Received quantity in crate", "2")
            setField("Cost per bottle", "1.25")
            click("Add product line")
            click("Coffee")
            click("UI Box Soda")
            assertTrue(findNode(prefix = "1 box = 6 pack").text.contains("stock is recorded in pack"))
            setField("Received quantity in box", "3")
            setField("Cost per pack", "2.00")
            click("Post receipt")
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { reopened ->
                assertEquals(29, reopened.stockLevels()["ui_crate_water"])
                assertEquals(21, reopened.stockLevels()["ui_box_soda"])
                assertEquals(6600L, reopened.supplierPayablePaise("ui_crate_dealer"))
                val purchaseAudit = reopened.auditEvents().filter { it.contains("purchase.received") }
                assertEquals("One receipt should produce one audit event", 1, purchaseAudit.size)
                assertTrue("Box conversion should be in receipt audit: $purchaseAudit",
                    purchaseAudit.single().contains("purchase_units=ui_box_soda:3:box:6:18:pack"))
                assertTrue("Crate conversion should be in the same receipt audit: $purchaseAudit",
                    purchaseAudit.single().contains(",ui_crate_water:2:crate:12:24:bottle"))
                val receipts = reopened.stockMovements().filter { it.reason == "purchase_receipt" }
                assertEquals(2, receipts.size)
                assertEquals(24, receipts.single { it.productId == "ui_crate_water" }.quantityDelta)
                assertEquals(18, receipts.single { it.productId == "ui_box_soda" }.quantityDelta)
                assertEquals(1, reopened.purchaseHistory().size)
                assertEquals(2, reopened.purchaseHistory().single().lines.size)
                CounterSnapshotIntegrity.requireConsistent(SqliteCounterPersistence(context).use { it.load()!! })
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.clear() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun inventoryRouteSavesMultiProductPhysicalCountAsOnePersistentSession() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val seed = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(seed.saveProduct(TapriProduct("ui_tea_count", "UI Count Tea", "Tea", 1000, true, false, true)).startsWith("Product saved"))
        assertTrue(seed.saveProduct(TapriProduct("ui_sugar_count", "UI Count Sugar", "Grocery", 2000, true, false, true)).startsWith("Product saved"))
        assertTrue(seed.confirmOpeningStock("ui_tea_count", 5, "count UI test baseline", "ui-count-seed-tea").contains("5 units"))
        assertTrue(seed.confirmOpeningStock("ui_sugar_count", 8, "count UI test baseline", "ui-count-seed-sugar").contains("8 units"))
        seed.close()

        val monitor = instrumentation.addMonitor(StockCountActivity::class.java.name, null, false)
        val historyMonitor = instrumentation.addMonitor(StockCountHistoryActivity::class.java.name, null, false)
        val inventory = instrumentation.startActivitySync(Intent(context, InventoryOverviewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var countActivity: StockCountActivity? = null
        var historyActivity: StockCountHistoryActivity? = null
        try {
            fun findNode(textPrefix: String? = null, hintPrefix: String? = null, description: String? = null): AccessibilityNodeInfo {
                repeat(100) {
                    var found: AccessibilityNodeInfo? = null
                    fun walk(node: AccessibilityNodeInfo) {
                        val text = node.text?.toString().orEmpty()
                        val hint = node.hintText?.toString().orEmpty()
                        val desc = node.contentDescription?.toString().orEmpty()
                        if (found == null && ((textPrefix != null && text.startsWith(textPrefix, true)) ||
                                (hintPrefix != null && hint.startsWith(hintPrefix, true)) || (description != null && desc == description))) found = node
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::walk)
                    }
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    root?.let(::walk)
                    found?.let { return it }
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Stock count UI element not found: text=$textPrefix hint=$hintPrefix description=$description")
            }
            assertTrue(findNode(textPrefix = "Count multiple products").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            countActivity = instrumentation.waitForMonitorWithTimeout(monitor, 5000) as? StockCountActivity
            assertNotNull("Inventory Overview should open CT-16 count screen", countActivity)
            assertTrue(findNode(description = "Count UI Count Tea").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(findNode(description = "Count UI Count Sugar").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            fun enter(hint: String, value: String) {
                assertTrue(findNode(hintPrefix = hint).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }))
            }
            enter("UI Count Tea physical quantity", "3")
            enter("UI Count Sugar physical quantity", "invalid")
            enter("Count reason", "evening shelf count")
            assertTrue(findNode(textPrefix = "Save selected counts atomically").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(findNode(textPrefix = "Enter a whole-number physical count").text.toString().contains("No changes were made"))
            assertEquals("3", findNode(hintPrefix = "UI Count Tea physical quantity").text.toString())
            assertTrue(findNode(description = "Count UI Count Tea").isChecked)
            enter("UI Count Sugar physical quantity", "0")
            assertTrue(findNode(textPrefix = "Save selected counts atomically").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(findNode(textPrefix = "Review physical stock count").isVisibleToUser)
            val reviewText = findNode(textPrefix = "Nothing changes until you confirm.").text.toString()
            assertTrue(reviewText.contains("UI Count Tea: prior 5, counted 3, variance -2 units"))
            assertTrue(reviewText.contains("UI Count Sugar: prior 8, counted 0, variance -8 units"))
            assertTrue(findNode(textPrefix = "Confirm and save counts").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue("Wait until the activity reports its committed result before reading the database",
                findNode(textPrefix = "Physical count saved").text.toString().startsWith("Physical count saved"))

            val verify = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            assertEquals(3, verify.stockLevels()["ui_tea_count"])
            assertEquals(0, verify.stockLevels()["ui_sugar_count"])
            assertEquals(2, verify.stockMovements().count { it.reason == "physical_count:evening shelf count" })
            assertTrue(verify.auditEvents().any { it.contains("stock.physical_count") && it.contains("products=ui_sugar_count,ui_tea_count") })
            assertTrue(verify.purchaseHistory().isEmpty())
            verify.close()
            val db = SqliteCounterPersistence(context)
            db.readableDatabase.rawQuery("SELECT COUNT(*) FROM sync_outbox WHERE command_id IN (SELECT command_id FROM audit_events WHERE event LIKE '% stock.physical_count%')", null).use {
                assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0))
            }
            db.close()

            val beforeHistory = SqliteCounterPersistence(context).use { it.load() ?: error("Physical count history source disappeared") }
            assertTrue(findNode(textPrefix = "Review stock count history").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            historyActivity = instrumentation.waitForMonitorWithTimeout(historyMonitor, 5000) as? StockCountHistoryActivity
            assertNotNull("CT-16 should open its read-only count history", historyActivity)
            val historyTexts = mutableListOf<String>()
            instrumentation.runOnMainSync {
                fun collect(view: View) {
                    if (view is TextView) historyTexts += view.text.toString()
                    if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
                }
                collect(requireNotNull(historyActivity).findViewById(android.R.id.content))
            }
            assertTrue(historyTexts.any { it == "Stock Count History · CT-16" })
            assertTrue(historyTexts.any { it == "Reason: evening shelf count" })
            assertTrue(historyTexts.any { it == "UI Count Tea · counted 3 units" })
            assertTrue(historyTexts.any { it == "UI Count Sugar · counted 0 units" })
            val afterHistory = SqliteCounterPersistence(context).use { it.load() ?: error("Count history removed the ledger") }
            assertEquals("Reading count history must not mutate inventory or audit state", beforeHistory, afterHistory)
        } finally {
            instrumentation.runOnMainSync { historyActivity?.finish(); countActivity?.finish(); inventory.finish() }
            instrumentation.removeMonitor(monitor)
            instrumentation.removeMonitor(historyMonitor)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun stockCountHistoryExportsThroughSystemPickerWithoutChangingLedger() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("export_count_tea", "Export Count Tea", "Tea", 1000, true, false, true)).startsWith("Product saved"))
            assertTrue(model.confirmPhysicalStockCounts(mapOf("export_count_tea" to 4), "initial export count", "export-count-physical").startsWith("Physical count saved"))
        }
        val before = SqliteCounterPersistence(context).use { it.load() ?: error("Count export fixture missing") }
        val activity = instrumentation.startActivitySync(Intent(context, StockCountHistoryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun find(prefix: String, editText: Boolean = false): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow
                fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if (node == null) return null
                    if (node.text?.toString()?.startsWith(prefix, true) == true &&
                        (!editText || node.className?.toString()?.endsWith("EditText") == true)) return node
                    for (index in 0 until node.childCount) visit(node.getChild(index))?.let { return it }
                    return null
                }
                return visit(root)
            }
            fun await(prefix: String, editText: Boolean = false): AccessibilityNodeInfo {
                repeat(100) { find(prefix, editText)?.let { return it }; Thread.sleep(100) }
                throw AssertionError("Stock count export UI not found: $prefix")
            }
            assertTrue(await("Export stock count history as CSV").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            var picker = ""
            val deadline = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < deadline) {
                picker = instrumentation.uiAutomation.rootInActiveWindow?.let { root ->
                    val values = mutableListOf<String>()
                    fun collect(node: AccessibilityNodeInfo?) { if (node == null) return; node.text?.toString()?.let(values::add); for (i in 0 until node.childCount) collect(node.getChild(i)) }
                    collect(root); values.joinToString(" | ")
                }.orEmpty()
                if (picker.contains("Downloads", true) && picker.contains("Save", true)) break
                Thread.sleep(100)
            }
            assertTrue("System Save picker should be visible: $picker", picker.contains("Save", true))
            val filename = "ct16-count-export-${System.currentTimeMillis()}.csv"
            assertTrue(await("chai-tapri-stock-count-history.csv", editText = true).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT,
                Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, filename) }))
            assertTrue(await("Save").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val status = await("Stock count history CSV exported")
            assertTrue(status.text.toString().contains("device clock"))
            val after = SqliteCounterPersistence(context).use { it.load() ?: error("Export removed local ledger") }
            assertEquals("Export must not mutate the count history or stock", before, after)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun customerDirectoryOpensDetailsWithPersistedCreditAndRepaymentHistory() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("ct22_tea", "CT22 Tea", "Chai", 1500, true, true, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("ct22_tea", 5, "synthetic CT-22 fixture", "ct22-stock").contains("5 units"))
        assertTrue(model.quickSale(listOf("ct22_tea" to 2), "udhar", "ct22-customer", "ct22-credit-sale").startsWith("Quick sale"))
        assertTrue(model.saveCustomerProfile(CustomerProfile("ct22-customer", "Priya Joshi", "+919911223344", true)).contains("saved"))
        assertTrue(model.repayCredit("ct22-customer", 1000, "ct22-credit-repayment").startsWith("Repayment"))
        model.close()

        val monitor = instrumentation.addMonitor(CustomerDetailsActivity::class.java.name, null, false)
        val directory = instrumentation.startActivitySync(Intent(context, CustomerCreditActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            var openButton: Button? = null
            instrumentation.runOnMainSync {
                fun find(view: View) {
                    if (view is Button && view.text.toString() == "Customer details") openButton = view
                    if (view is ViewGroup) for (index in 0 until view.childCount) view.getChildAt(index)?.let(::find)
                }
                find(directory.findViewById(android.R.id.content))
                assertTrue("Directory should expose the persisted account detail action", openButton != null)
                assertTrue(openButton!!.performClick())
            }
            val details = instrumentation.waitForMonitorWithTimeout(monitor, 5000) as? CustomerDetailsActivity
            assertNotNull("Directory action should open CT-22", details)
            val strings = mutableListOf<String>()
            instrumentation.runOnMainSync {
                fun collect(view: View) {
                    if (view is TextView) strings += view.text.toString()
                    if (view is ViewGroup) for (index in 0 until view.childCount) view.getChildAt(index)?.let(::collect)
                }
                collect(details!!.findViewById(android.R.id.content))
            }
            assertTrue(strings.contains("Account ID: ct22-customer"))
            assertTrue(strings.contains("Credit extended: ₹30.00"))
            assertTrue(strings.contains("Repaid: ₹10.00"))
            assertTrue(strings.contains("Outstanding: ₹20.00"))
            assertTrue(strings.contains("Name: Priya Joshi"))
            assertTrue(strings.any { it.contains("customer_repayment") && it.contains("device local time") })
            assertTrue(strings.any { it.contains("Oldest open credit:") && it.contains("since order (device clock)") && it.contains("No due date is recorded") })
            assertTrue(strings.any { it.contains("Contact:") && it.contains("3344") })
            assertFalse(strings.any { it.contains("+919911223344") })
            assertTrue(strings.any { it.contains("customer_repayment") && it.contains("₹10.00") && it.contains("staff_declared") })
            var editProfile: Button? = null
            instrumentation.runOnMainSync {
                fun find(view: View) {
                    if (view is Button && view.text.toString() == "Edit customer profile") editProfile = view
                    if (view is ViewGroup) for (index in 0 until view.childCount) view.getChildAt(index)?.let(::find)
                }
                find(details!!.findViewById(android.R.id.content))
                assertNotNull("Owner should be able to edit the profile from customer details", editProfile)
                assertTrue(editProfile!!.performClick())
            }
            instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            val afterDismissal = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            try {
                assertEquals("Priya Joshi", afterDismissal.customerProfiles().single { it.customerId == "ct22-customer" }.displayName)
                assertEquals(2000, afterDismissal.creditBalance("ct22-customer"))
                assertEquals(1, afterDismissal.allOrders().size)
                assertEquals(3, afterDismissal.stockLevels()["ct22_tea"])
            } finally { afterDismissal.close() }
            instrumentation.runOnMainSync { details!!.finish(); directory.finish() }
        } finally {
            instrumentation.removeMonitor(monitor)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun customerDetailsEditRevokesConsentThroughUiWithoutChangingCreditOrStock() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("ct22_edit_tea", "Edit Tea", "Chai", 1200, true, true, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("ct22_edit_tea", 6, "synthetic CT-22 editor fixture", "ct22-edit-stock").contains("6 units"))
        assertTrue(model.quickSale(listOf("ct22_edit_tea" to 2), "udhar", "ct22-edit-customer", "ct22-edit-credit").startsWith("Quick sale"))
        assertTrue(model.saveCustomerProfile(CustomerProfile("ct22-edit-customer", "Asha Rao", "+919900112233", true)).contains("saved"))
        model.close()

        val activity = instrumentation.startActivitySync(
            Intent(context, CustomerDetailsActivity::class.java)
                .putExtra(CustomerDetailsActivity.EXTRA_CUSTOMER_ID, "ct22-edit-customer")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as CustomerDetailsActivity
        try {
            var editButton: Button? = null
            instrumentation.runOnMainSync {
                fun find(view: View) {
                    if (view is Button && view.text.toString() == "Edit customer profile") editButton = view
                    if (view is ViewGroup) for (index in 0 until view.childCount) view.getChildAt(index)?.let(::find)
                }
                find(activity.findViewById(android.R.id.content))
                assertNotNull(editButton)
                assertTrue(editButton!!.performClick())
            }
            var dialog: AlertDialog? = null
            instrumentation.runOnMainSync { dialog = activity.profileEditorDialog }
            assertNotNull("Profile editor should be shown", dialog)
            instrumentation.runOnMainSync {
                val dialogContent = dialog!!.window!!.decorView
                var nameField: EditText? = null
                var consent: android.widget.CheckBox? = null
                fun find(view: View) {
                    if (view is EditText && view.hint.toString() == "Customer name") nameField = view
                    if (view is android.widget.CheckBox && view.text.toString().startsWith("Customer agreed to store this number")) consent = view
                    if (view is ViewGroup) for (index in 0 until view.childCount) view.getChildAt(index)?.let(::find)
                }
                find(dialogContent)
                assertNotNull("Customer name input should be available", nameField)
                assertNotNull("Contact consent checkbox should be available", consent)
                assertTrue(consent!!.isChecked)
                nameField!!.setText("Asha Updated")
                consent!!.isChecked = false
                assertTrue(dialog!!.getButton(AlertDialog.BUTTON_POSITIVE).performClick())
            }
            instrumentation.waitForIdleSync()

            instrumentation.runOnMainSync { activity.finish() }
            val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            try {
                val profile = reopened.customerProfiles().single { it.customerId == "ct22-edit-customer" }
                assertEquals("Asha Updated", profile.displayName)
                assertNull(profile.phone)
                assertFalse(profile.contactConsent)
                assertEquals(2400, reopened.creditBalance("ct22-edit-customer"))
                assertEquals(1, reopened.allOrders().size)
                assertEquals(4, reopened.stockLevels()["ct22_edit_tea"])
            } finally { reopened.close() }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun customerDetailsAddProfileUiCreatesOptionalContactWithoutChangingCredit() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("ct22_add_tea", "Add Tea", "Chai", 1000, true, true, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("ct22_add_tea", 5, "synthetic CT-22 add fixture", "ct22-add-stock").contains("5 units"))
        assertTrue(model.quickSale(listOf("ct22_add_tea" to 1), "udhar", "ct22-add-customer", "ct22-add-credit").startsWith("Quick sale"))
        model.close()

        val activity = instrumentation.startActivitySync(
            Intent(context, CustomerDetailsActivity::class.java)
                .putExtra(CustomerDetailsActivity.EXTRA_CUSTOMER_ID, "ct22-add-customer")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as CustomerDetailsActivity
        try {
            var addButton: Button? = null
            instrumentation.runOnMainSync {
                fun find(view: View) {
                    if (view is Button && view.text.toString() == "Add customer profile") addButton = view
                    if (view is ViewGroup) for (index in 0 until view.childCount) view.getChildAt(index)?.let(::find)
                }
                find(activity.findViewById(android.R.id.content))
                assertNotNull("Owner should be able to add a profile from an unprofiled credit account", addButton)
                assertTrue(addButton!!.performClick())
            }
            var dialog: AlertDialog? = null
            instrumentation.runOnMainSync { dialog = activity.profileEditorDialog }
            assertNotNull(dialog)
            instrumentation.runOnMainSync {
                val dialogContent = dialog!!.window!!.decorView
                var nameField: EditText? = null
                var consent: android.widget.CheckBox? = null
                fun find(view: View) {
                    if (view is EditText && view.hint.toString() == "Customer name") nameField = view
                    if (view is android.widget.CheckBox && view.text.toString().startsWith("Customer agreed to store this number")) consent = view
                    if (view is ViewGroup) for (index in 0 until view.childCount) view.getChildAt(index)?.let(::find)
                }
                find(dialogContent)
                assertNotNull(nameField)
                assertNotNull(consent)
                assertFalse("Phone consent must be optional and off by default", consent!!.isChecked)
                nameField!!.setText("Nisha Patel")
                assertTrue(dialog!!.getButton(AlertDialog.BUTTON_POSITIVE).performClick())
            }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { activity.finish() }
            val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            try {
                val profile = reopened.customerProfiles().single { it.customerId == "ct22-add-customer" }
                assertEquals("Nisha Patel", profile.displayName)
                assertNull(profile.phone)
                assertFalse(profile.contactConsent)
                assertEquals(1000, reopened.creditBalance("ct22-add-customer"))
                assertEquals(1, reopened.allOrders().size)
                assertEquals(4, reopened.stockLevels()["ct22_add_tea"])
            } finally { reopened.close() }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun managerCustomerDetailsHidesOwnerOnlyProfileEditor() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveCustomerProfile(CustomerProfile("ct22-manager-customer", "Manager Customer")).contains("saved"))
        model.close()
        instrumentation.runOnMainSync {
            LocalSessionState.establishStaff("ct22-manager", "Synthetic Manager", StaffRole.MANAGER)
        }
        val activity = instrumentation.startActivitySync(
            Intent(context, CustomerDetailsActivity::class.java)
                .putExtra(CustomerDetailsActivity.EXTRA_CUSTOMER_ID, "ct22-manager-customer")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as CustomerDetailsActivity
        try {
            instrumentation.runOnMainSync {
                var editor: Button? = null
                fun find(view: View) {
                    if (view is Button && view.text.toString() == "Edit customer profile") editor = view
                    if (view is ViewGroup) for (index in 0 until view.childCount) view.getChildAt(index)?.let(::find)
                }
                find(activity.findViewById(android.R.id.content))
                assertNull("Manager role must not expose the owner-only profile editor", editor)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.establish("Synthetic test owner") }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun customerDirectorySearchFiltersAccountIdsAndNamesCaseInsensitively() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("ct21_tea", "CT21 Tea", "Chai", 1000, true, true, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("ct21_tea", 5, "synthetic CT-21 search fixture", "ct21-stock").contains("5 units"))
        assertTrue(model.quickSale(listOf("ct21_tea" to 1), "udhar", "account-alpha", "ct21-alpha-sale").startsWith("Quick sale"))
        assertTrue(model.quickSale(listOf("ct21_tea" to 1), "udhar", "Account-Beta", "ct21-beta-sale").startsWith("Quick sale"))
        assertTrue(model.saveCustomerProfile(CustomerProfile("Account-Beta", "Priya Nair")).contains("saved"))
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, CustomerCreditActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            var search: EditText? = null
            var alphaCard: View? = null
            var betaCard: View? = null
            instrumentation.runOnMainSync {
                fun collect(view: View) {
                    if (view is EditText && view.hint.toString() == "Search customer accounts") search = view
                    if (view is TextView && view.text.toString() == "account-alpha") alphaCard = view.parent as? View
                    if (view is TextView && view.text.toString() == "Account-Beta") betaCard = view.parent as? View
                    if (view is ViewGroup) for (index in 0 until view.childCount) view.getChildAt(index)?.let(::collect)
                }
                collect(activity.findViewById(android.R.id.content))
                assertNotNull("Directory search input should be present", search)
                assertNotNull(alphaCard); assertNotNull(betaCard)
                search!!.setText("pRiYa")
                assertEquals(View.GONE, alphaCard!!.visibility)
                assertEquals(View.VISIBLE, betaCard!!.visibility)
                search!!.setText("ALPHA")
                assertEquals(View.VISIBLE, alphaCard!!.visibility)
                assertEquals(View.GONE, betaCard!!.visibility)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun customerProfileCreationStoresConsentedContactAndKeepsPiiOutOfAudit() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        var model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        val missingConsent = model.saveCustomerProfile(CustomerProfile("profile-asha", "Asha Sharma", "+919876543210", false))
        assertTrue(missingConsent.contains("consent"))
        assertTrue(model.customerProfiles().isEmpty())
        assertTrue(model.saveCustomerProfile(CustomerProfile("profile-asha", "Asha Sharma", "+919876543210", true)).contains("saved"))
        assertTrue(model.saveCustomerProfile(CustomerProfile("profile-asha", "Changed Name")).contains("already uses"))
        assertTrue(model.saveProduct(TapriProduct("profile_tea", "Profile Test Tea", "Chai", 1000, true, true, true)).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("profile_tea", 3, "profile persistence fixture", "profile-stock").contains("3 units"))
        assertTrue(model.quickSale(listOf("profile_tea" to 1), "cash", commandId = "profile-trigger-sale").startsWith("Quick sale"))
        model.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        val profile = model.customerProfiles().single()
        assertEquals("profile-asha", profile.customerId)
        assertEquals("Asha Sharma", profile.displayName)
        assertEquals("+919876543210", profile.phone)
        assertTrue(profile.contactConsent)
        val profileAudit = model.auditEvents().single { it.contains("customer.profile_saved") }
        assertTrue(profileAudit.contains("customer.profile_saved"))
        assertFalse(profileAudit.contains("profile-asha"))
        assertFalse(profileAudit.contains("Asha Sharma"))
        assertFalse(profileAudit.contains("+919876543210"))
        val store = SqliteCounterPersistence(context)
        store.readableDatabase.rawQuery("SELECT command_id FROM audit_events WHERE event LIKE 'customer.profile_saved%'", null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            val commandId = cursor.getString(0)
            assertEquals(1, store.readableDatabase.rawQuery("SELECT COUNT(*) FROM command_receipts WHERE command_id=?", arrayOf(commandId)).use { it.moveToFirst(); it.getInt(0) })
            assertEquals(1, store.readableDatabase.rawQuery("SELECT COUNT(*) FROM sync_outbox WHERE command_id=?", arrayOf(commandId)).use { it.moveToFirst(); it.getInt(0) })
        }
        store.close()
        model.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun customerProfileUpdateRevokesContactAndAuditsWithoutChangingCredit() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveCustomerProfile(CustomerProfile("profile-revoke", "Asha Sharma", "+919876543210", true)).contains("saved"))
        val before = model.customerProfiles().single()
        val update = model.updateCustomerProfile(before.copy(displayName = "Asha S." , phone = null, contactConsent = false))
        assertTrue(update, update.contains("updated"))
        val after = model.customerProfiles().single()
        assertEquals("Asha S.", after.displayName)
        assertNull(after.phone)
        assertFalse(after.contactConsent)
        assertEquals(before.createdAt, after.createdAt)
        assertTrue(after.updatedAt >= before.updatedAt)
        assertEquals(0, model.creditBalance("profile-revoke"))
        val store = SqliteCounterPersistence(context)
        store.readableDatabase.rawQuery("SELECT command_id,event FROM audit_events WHERE event LIKE 'customer.profile_updated%'", null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            val commandId = cursor.getString(0)
            val updateEvent = cursor.getString(1)
            assertTrue(updateEvent.contains("consent_revoked=true"))
            assertFalse(updateEvent.contains("profile-revoke"))
            assertFalse(updateEvent.contains("Asha"))
            assertFalse(updateEvent.contains("+919876543210"))
            assertEquals(1, store.readableDatabase.rawQuery("SELECT COUNT(*) FROM command_receipts WHERE command_id=?", arrayOf(commandId)).use { it.moveToFirst(); it.getInt(0) })
            assertEquals(1, store.readableDatabase.rawQuery("SELECT COUNT(*) FROM sync_outbox WHERE command_id=?", arrayOf(commandId)).use { it.moveToFirst(); it.getInt(0) })
        }
        store.close()
        model.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun schemaV18ToV19AddsOptionalReorderThresholdWithoutChangingStockOrOrders() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        var model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        val product = TapriProduct("migration_tea", "Migration Tea", "Chai", 1200, true, true, true, reorderThreshold = 4)
        assertTrue(model.saveProduct(product).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("migration_tea", 7, "migration fixture", "threshold-stock").contains("7 units"))
        assertTrue(model.quickSale(listOf("migration_tea" to 2), "cash", commandId = "threshold-sale").startsWith("Quick sale"))
        model.close()

        val legacy = SqliteCounterPersistence(context)
        legacy.writableDatabase.execSQL("ALTER TABLE product_catalog DROP COLUMN reorder_threshold")
        legacy.writableDatabase.version = 18
        legacy.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(34, SqliteCounterPersistence.DATABASE_VERSION)
        assertEquals(null, model.products().single { it.productId == "migration_tea" }.reorderThreshold)
        assertEquals(1, model.allOrders().size)
        assertEquals(2400, model.allOrders().single().salePaise)
        assertEquals(5, model.stockLevels()["migration_tea"])
        assertTrue(model.saveProduct(product.copy(reorderThreshold = 3)).contains("Product saved"))
        model.close()
        val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(3, reopened.products().single { it.productId == "migration_tea" }.reorderThreshold)
        assertEquals(5, reopened.stockLevels()["migration_tea"])
        reopened.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun schemaV16ToV18AddsCustomerProfilesAndOutboxPayloadsWithoutChangingFinancialRecords() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        var model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("migration_tea", "Migration Tea", "Chai", 1200, true, true, true)).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("migration_tea", 4, "v16 migration stock fixture", "migration-stock").contains("4 units"))
        assertTrue(model.quickSale(listOf("migration_tea" to 2), "udhar", "legacy-account", "migration-credit-sale").startsWith("Quick sale"))
        model.close()

        val oldStore = SqliteCounterPersistence(context)
        val oldDb = oldStore.writableDatabase
        oldDb.execSQL("DROP TABLE customer_profiles")
        oldDb.execSQL("ALTER TABLE product_catalog DROP COLUMN reorder_threshold")
        oldDb.version = 16
        oldStore.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(34, SqliteCounterPersistence.DATABASE_VERSION)
        assertEquals(1, model.allOrders().size)
        assertEquals(2400, model.allOrders().single().salePaise)
        assertEquals(2400, model.creditBalance("legacy-account"))
        assertTrue(model.customerProfiles().isEmpty())
        assertTrue(model.saveCustomerProfile(CustomerProfile("legacy-account", "Legacy Customer")).contains("saved"))
        assertTrue(model.quickSale(listOf("migration_tea" to 1), "cash", commandId = "post-migration-sale").startsWith("Quick sale"))
        model.close()
        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals("Legacy Customer", model.customerProfiles().single().displayName)
        assertEquals(2, model.allOrders().size)
        assertEquals(2400, model.creditBalance("legacy-account"))
        model.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun customerDirectoryAddProfileDialogSavesContactOnlyAfterConsent() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val activity = instrumentation.startActivitySync(Intent(context, CustomerCreditActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitNode(textPrefix: String? = null, hint: String? = null, className: String? = null): AccessibilityNodeInfo {
                val lastVisibleText = linkedSetOf<String>()
                repeat(100) {
                    var selected: AccessibilityNodeInfo? = null
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun walk(node: AccessibilityNodeInfo) {
                        val text = node.text?.toString().orEmpty()
                        if (text.isNotBlank()) lastVisibleText += text.take(100)
                        val matches = when {
                            textPrefix != null -> text.startsWith(textPrefix, ignoreCase = true)
                            hint != null -> node.hintText?.toString() == hint
                            else -> node.className?.toString() == className
                        }
                        if (selected == null && matches) selected = node
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::walk)
                    }
                    root?.let(::walk)
                    selected?.let { return it }
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Customer profile UI element was not found: text=$textPrefix hint=$hint class=$className; visible=${lastVisibleText.take(30).joinToString(" | ")}")
            }
            fun clickText(text: String) { assertTrue(awaitNode(textPrefix = text).performAction(AccessibilityNodeInfo.ACTION_CLICK)) }
            fun setConsent(checked: Boolean) {
                val text = "Customer agreed to store this number"
                if (awaitNode(textPrefix = text).isChecked != checked) clickText(text)
                assertEquals(checked, awaitNode(textPrefix = text).isChecked)
            }
            fun enter(hint: String, value: String) {
                val args = android.os.Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
                repeat(20) {
                    val field = awaitNode(hint = hint)
                    val visible = field.text?.toString().orEmpty()
                    // Android may expose the hint as node.text while an empty EditText is focused.
                    // Do not treat that initial hint as proof that an empty replacement was entered;
                    // issue ACTION_SET_TEXT first and verify the persisted profile after saving.
                    if (visible == value) return
                    assertTrue(awaitNode(hint = hint).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                    Thread.sleep(100)
                }
                val visible = awaitNode(hint = hint).text?.toString().orEmpty()
                assertTrue("Accessibility text entry did not settle for $hint: $visible", visible == value || (value.isEmpty() && visible == hint))
            }

            clickText("Add customer")
            clickText("Create new customer")
            enter("Customer name", "Meera Joshi")
            enter("Phone number (optional)", "+919811223344")
            setConsent(true)
            clickText("Save profile")

            val saveFeedback = mutableListOf<String>()
            instrumentation.runOnMainSync {
                fun collectFeedback(view: View) {
                    if (view is TextView) saveFeedback += view.text.toString()
                    if (view is ViewGroup) for (index in 0 until view.childCount) view.getChildAt(index)?.let(::collectFeedback)
                }
                collectFeedback(activity.findViewById(android.R.id.content))
            }
            assertTrue("Profile form should show saved confirmation; visible text: $saveFeedback", saveFeedback.any { it.contains("Customer profile saved") })

            val saved = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val profile = saved.customerProfiles().singleOrNull()
            assertNotNull("Confirmed profile save must be durable; visible text: $saveFeedback", profile)
            profile!!
            assertTrue("New customer should receive an application-generated account ID", profile.customerId.startsWith("cust-") && profile.customerId.length > 20)
            assertEquals("Meera Joshi", profile.displayName)
            assertEquals("+919811223344", profile.phone)
            assertTrue(profile.contactConsent)
            saved.close()
            val visibleText = mutableListOf<String>()
            instrumentation.runOnMainSync {
                fun collect(view: View) {
                    if (view is TextView) visibleText += view.text.toString()
                    if (view is ViewGroup) for (index in 0 until view.childCount) view.getChildAt(index)?.let(::collect)
                }
                collect(activity.findViewById(android.R.id.content))
            }
            assertTrue(visibleText.contains("Meera Joshi"))
            assertTrue(visibleText.any { it.contains("Contact:") && it.contains("3344") })
            assertFalse(visibleText.any { it.contains("+919811223344") })

            clickText("Edit profile / contact consent")
            clickText("Clear saved phone and revoke consent")
            instrumentation.waitForIdleSync()
            val revoked = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val revokedProfile = revoked.customerProfiles().single()
            assertEquals("Meera Joshi", revokedProfile.displayName)
            assertNull(revokedProfile.phone)
            assertFalse(revokedProfile.contactConsent)
            revoked.close()
        } finally {
            instrumentation.runOnMainSync {
                (activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
                activity.window.decorView.clearFocus()
                activity.finish()
            }
            Thread.sleep(300)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun customerDirectoryLinksProfileToSelectedExistingCreditAccount() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val setup = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(setup.saveProduct(TapriProduct("ct21_link_tea", "Link Tea", "Chai", 1000, true, true, true)).startsWith("Product saved"))
        assertTrue(setup.confirmOpeningStock("ct21_link_tea", 4, "synthetic linked account", "ct21-link-stock").contains("4 units"))
        assertTrue(setup.quickSale(listOf("ct21_link_tea" to 1), "udhar", "legacy-credit-account", "ct21-link-credit").startsWith("Quick sale"))
        setup.close()

        LocalSessionState.establishStaff("ct21-link-manager", "Synthetic Customer Manager", StaffRole.MANAGER)
        var activity: Activity? = null
        try {
            activity = instrumentation.startActivitySync(Intent(context, CustomerCreditActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            fun awaitNode(text: String): AccessibilityNodeInfo {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                        if (node.text?.toString()?.equals(text, ignoreCase = true) == true) return AccessibilityNodeInfo.obtain(node)
                        for (index in 0 until node.childCount) node.getChild(index)?.let { child ->
                            val found = walk(child)
                            child.recycle()
                            if (found != null) return found
                        }
                        return null
                    }
                    root?.let { rootNode ->
                        val found = walk(rootNode)
                        rootNode.recycle()
                        if (found != null) return found
                    }
                    Thread.sleep(100)
                }
                val visible = mutableListOf<String>()
                val root = instrumentation.uiAutomation.rootInActiveWindow
                fun collect(node: AccessibilityNodeInfo) {
                    node.text?.toString()?.takeIf(String::isNotBlank)?.let(visible::add)
                    for (index in 0 until node.childCount) node.getChild(index)?.let { child ->
                        collect(child)
                        child.recycle()
                    }
                }
                root?.let { collect(it); it.recycle() }
                throw AssertionError("Customer link option not found: $text; authenticated=${LocalSessionState.authenticated}, manager=${LocalSessionState.isManager}, activityFinishing=${activity?.isFinishing}, visible=${visible.take(30).joinToString(" | ")}")
            }
            fun click(text: String) {
                val node = awaitNode(text)
                try { assertTrue("Could not click $text", node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) }
                finally { node.recycle() }
            }
            fun enter(hint: String, value: String) {
                val node = awaitNode(hint)
                try {
                    assertTrue(node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                    }))
                } finally { node.recycle() }
            }

            click("Add customer")
            click("Link an existing credit account")
            click("legacy-credit-account")
            enter("Customer name", "Existing Udhar Customer")
            click("Save profile")
            instrumentation.waitForIdleSync()

            val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            try {
                val profile = reopened.customerProfiles().single()
                assertEquals("legacy-credit-account", profile.customerId)
                assertEquals("Existing Udhar Customer", profile.displayName)
                assertEquals("Linking a profile must not change the existing credit balance", 1000, reopened.creditBalance("legacy-credit-account"))
                assertEquals(1, reopened.allOrders().size)
                assertEquals(3, reopened.stockLevels()["ct21_link_tea"])
            } finally { reopened.close() }
        } finally {
            instrumentation.runOnMainSync { activity?.finish(); LocalSessionState.clear() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun orderDetailsScreenReadsPersistedFinancialStockAndAuditRecords() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("chai_detail", "Detail Chai", "Chai", 1500, true, true, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("chai_detail", 4, "synthetic detail test count", "detail-stock").contains("4 units"))
        assertTrue(model.quickSale(listOf("chai_detail" to 2), "cash", commandId = "detail-sale").startsWith("Quick sale"))
        val detailAudit = model.auditRecords().single { it.commandId == "detail-sale" }
        assertTrue("Audit record should retain its locally recorded timestamp", detailAudit.createdAtEpochMs > 0L)
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, OrderDetailsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(OrderDetailsActivity.EXTRA_ORDER_NUMBER, 12))
        val strings = mutableListOf<String>()
        fun collect(view: View) {
            if (view is TextView) strings += view.text.toString()
            if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
        }
        collect(activity.findViewById(android.R.id.content))
        assertTrue(strings.contains("Order #12"))
        assertTrue(strings.any { it.contains("Delivered sale: ₹30.00") })
        assertTrue(strings.any { it.contains("Collections recorded: ₹30.00") })
        assertTrue(strings.any { it.contains("chai_detail · -2 units · quick_sale") })
        assertTrue(strings.any { it.contains("quick_sale #12") })
        assertTrue(strings.any { it.contains("Local time:") && it.contains("quick_sale #12") })
        assertTrue(strings.any { it.contains("device's clock") && it.contains("not server-verified") })
        instrumentation.runOnMainSync { activity.finish() }
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun managerCanCorrectUnhandedLineFromOrderDetailsWithoutChangingPaymentsOrStock() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("chai", "Regular Chai", "Chai", 1500, true, true, true)).contains("Product saved"))
        assertTrue(model.saveProduct(TapriProduct("samosa", "Samosa", "Snacks", 2000, true, false, true)).contains("Product saved"))
        assertTrue(model.apply("detail-correction-create", ProposedCommand("create", null, "new order", "chai", 2)).contains("Order #12 created"))
        assertTrue(model.apply("detail-correction-add", ProposedCommand("add", 12, "add samosa", "samosa", 1, expectedRevision = model.allOrders().single().revision)).contains("Added 1"))
        val originalRevision = model.allOrders().single().revision
        model.close()
        LocalSessionState.establishStaff("detail-manager", "Detail Manager", StaffRole.MANAGER)

        val activity = instrumentation.startActivitySync(Intent(context, OrderDetailsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(OrderDetailsActivity.EXTRA_ORDER_NUMBER, 12))
        try {
            var correctionButton: Button? = null
            instrumentation.runOnMainSync {
                fun visit(view: View) {
                    if (view is Button && view.text.toString() == "Correct unhanded quantity · Regular Chai") correctionButton = view
                    if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
                }
                visit(activity.findViewById(android.R.id.content))
                assertNotNull("Manager should see an unhanded-line correction", correctionButton)
                correctionButton!!.performClick()
            }

            val ui = instrumentation.uiAutomation
            var clicked = false
            var reasonEntered = false
            var visibleDialogText = ""
            repeat(80) {
                if (!clicked) {
                    val root = ui.rootInActiveWindow
                    fun enterReason(node: AccessibilityNodeInfo): Boolean {
                        if (node.className == EditText::class.java.name && node.contentDescription == "Correction reason") {
                            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Customer changed mind") }
                            reasonEntered = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                            return reasonEntered
                        }
                        for (index in 0 until node.childCount) node.getChild(index)?.let { child -> if (enterReason(child)) return true }
                        return false
                    }
                    fun clickText(node: AccessibilityNodeInfo): Boolean {
                        val text = node.text?.toString().orEmpty()
                        if (text.isNotBlank()) visibleDialogText += "$text | "
                        if (text.contains("Remove quantity", ignoreCase = true)) {
                            if (!reasonEntered && root != null) enterReason(root)
                            else return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        }
                        for (index in 0 until node.childCount) node.getChild(index)?.let { child -> if (clickText(child)) return true }
                        return false
                    }
                    if (root != null) clicked = clickText(root)
                    if (!clicked) Thread.sleep(100)
                }
            }
            assertTrue("Confirmation dialog should expose an explicit remove action; visible text: $visibleDialogText", clicked)
            instrumentation.waitForIdleSync()
            Thread.sleep(500)
            val correctionUiText = mutableListOf<String>()
            instrumentation.runOnMainSync {
                fun collect(view: View) {
                    if (view is TextView) correctionUiText += view.text.toString()
                    if (view is ViewGroup) for (index in 0 until view.childCount) collect(view.getChildAt(index))
                }
                collect(activity.findViewById(android.R.id.content))
            }
            SqliteCounterPersistence(context).use { db ->
                val snapshot = db.load() ?: error("Corrected snapshot missing")
                val order = snapshot.orders.single { it.number == 12 }
                assertEquals("Correction result: $correctionUiText", originalRevision + 1, order.revision)
                assertTrue(order.lines.none { it.productId == "chai" })
                assertEquals(1, order.lines.single { it.productId == "samosa" }.quantity)
                assertTrue("Correction audit actor/event: ${db.loadAuditRecords().joinToString { "${it.actorId}:${it.event}" }}", db.loadAuditRecords().any { it.event.contains("remove #12") && it.event.contains("reason=Customer changed mind") && it.actorId == "detail-manager" })
                assertTrue(snapshot.paymentEntries.isEmpty())
                assertTrue(snapshot.stockMovements.isEmpty())
                assertFalse(order.salePosted)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.establish("Synthetic test owner") }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun managerCanCancelUnhandedRemainderFromOrderDetailsWithoutReversingDeliveredSale() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic owner")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("cancel_chai", "Cancellation Chai", "Chai", 1000, true, true, true)).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("cancel_chai", 5, "synthetic order cancellation", "cancel-detail-stock").contains("5 units"))
        assertTrue(model.apply("cancel-detail-create", ProposedCommand("create", null, "two chai", "cancel_chai", 2)).contains("Order #12 created"))
        var order = model.allOrders().single()
        assertTrue(model.apply("cancel-detail-ready", ProposedCommand("ready", 12, "ready", expectedRevision = order.revision)).contains("ready"))
        order = model.allOrders().single()
        assertTrue(model.partialHandover(12, mapOf("cancel_chai" to 1), "cancel-detail-partial", order.revision).contains("Handed over"))
        order = model.allOrders().single()
        val revisionBeforeCancel = order.revision
        model.close()
        LocalSessionState.establishStaff("cancel-detail-manager", "Cancellation Manager", StaffRole.MANAGER)

        val activity = instrumentation.startActivitySync(Intent(context, OrderDetailsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(OrderDetailsActivity.EXTRA_ORDER_NUMBER, 12))
        try {
            var cancelButton: Button? = null
            instrumentation.runOnMainSync {
                fun visit(view: View) {
                    if (view is Button && view.text.toString() == "Cancel unhanded remainder") cancelButton = view
                    if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
                }
                visit(activity.findViewById(android.R.id.content))
                assertNotNull("Manager should see the cancel-remainder action", cancelButton)
                cancelButton!!.performClick()
            }
            val ui = instrumentation.uiAutomation
            fun awaitAndClick(text: String, enterReason: Boolean = false) {
                var clicked = false
                var reasonEntered = false
                fun describe(node: AccessibilityNodeInfo?, limit: Int = 36): String {
                    if (node == null) return "<no-root>"
                    val labels = mutableListOf<String>()
                    fun visit(current: AccessibilityNodeInfo) {
                        if (labels.size >= limit) return
                        val value = current.text?.toString()?.takeIf { it.isNotBlank() }
                            ?: current.contentDescription?.toString()?.takeIf { it.isNotBlank() }
                        if (value != null) labels += "${current.className}:$value"
                        for (index in 0 until current.childCount) current.getChild(index)?.let(::visit)
                    }
                    visit(node)
                    return labels.joinToString(" | ").ifEmpty { "<no-text-nodes>" }
                }
                repeat(100) {
                    if (!clicked) {
                        val root = ui.rootInActiveWindow
                        if (enterReason && !reasonEntered && root != null) {
                            fun enter(node: AccessibilityNodeInfo): Boolean {
                                if (node.className == EditText::class.java.name && node.contentDescription == "Cancellation reason") {
                                    val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Customer cancelled remainder") }
                                    reasonEntered = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                                    return reasonEntered
                                }
                                for (index in 0 until node.childCount) node.getChild(index)?.let { if (enter(it)) return true }
                                return false
                            }
                            enter(root)
                        }
                        fun find(node: AccessibilityNodeInfo): Boolean {
                            if (node.text?.toString().equals(text, ignoreCase = true)) return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            for (index in 0 until node.childCount) node.getChild(index)?.let { if (find(it)) return true }
                            return false
                        }
                        if (root != null) clicked = find(root)
                        if (!clicked) Thread.sleep(100)
                    }
                }
                if (!clicked) {
                    val activeWindow = describe(ui.rootInActiveWindow)
                    val windows = ui.windows.joinToString(" || ") { window ->
                        "type=${window.type} title=${window.title} root=${describe(window.root)}"
                    }
                    assertTrue(
                        "Dialog action '$text' should appear${if (enterReason) " after entering the required reason" else ""}; active=$activeWindow; windows=$windows",
                        clicked
                    )
                }
                instrumentation.waitForIdleSync()
                Thread.sleep(250)
            }
            awaitAndClick("Review cancellation", enterReason = true)
            awaitAndClick("Record cancellation")

            SqliteCounterPersistence(context).use { db ->
                val snapshot = db.load() ?: error("Cancelled snapshot missing")
                val cancelled = snapshot.orders.single { it.number == 12 }
                assertEquals(Fulfillment.CANCELLED, cancelled.fulfillment)
                assertEquals(revisionBeforeCancel + 1, cancelled.revision)
                assertEquals(1000, cancelled.lines.single { it.productId == "cancel_chai" }.deliveredQuantity * cancelled.lines.single { it.productId == "cancel_chai" }.unitPricePaise)
                assertEquals("Customer cancelled remainder", cancelled.cancelReason)
                assertEquals(1, snapshot.stockMovements.count { it.orderNumber == 12 && it.quantityDelta < 0 })
                assertTrue(snapshot.paymentEntries.none { it.orderNumber == 12 })
                assertTrue(db.loadAuditRecords().any { it.commandId.startsWith("order-cancel-") && it.event.contains("reason=Customer cancelled remainder") && it.actorId == "cancel-detail-manager" })
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.establish("Synthetic test owner") }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun ownerCanAdjustUnhandedOrderPriceWithReasonWithoutChangingCatalogueStockOrPayments() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic price owner")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("price_chai", "Price Chai", "Chai", 1000, true, true, true)).contains("Product saved"))
        assertTrue(model.confirmOpeningStock("price_chai", 5, "synthetic price correction", "price-detail-stock").contains("5 units"))
        assertTrue(model.apply("price-detail-create", ProposedCommand("create", null, "two chai", "price_chai", 2)).contains("Order #12 created"))
        val originalRevision = model.allOrders().single().revision
        val stockBefore = model.stockLevels().toMap()
        model.close()

        val activity = instrumentation.startActivitySync(Intent(context, OrderDetailsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(OrderDetailsActivity.EXTRA_ORDER_NUMBER, 12))
        try {
            var adjustmentButton: Button? = null
            instrumentation.runOnMainSync {
                fun visit(view: View) {
                    if (view is Button && view.text.toString() == "Adjust price for Price Chai") adjustmentButton = view
                    if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
                }
                visit(activity.findViewById(android.R.id.content))
                assertNotNull("Owner should see the pre-fulfillment price action", adjustmentButton)
                adjustmentButton!!.performClick()
            }

            val ui = instrumentation.uiAutomation
            var reviewClicked = false
            var priceEntered = false
            var reasonEntered = false
            repeat(100) {
                if (!reviewClicked) {
                    val root = ui.rootInActiveWindow
                    if (root != null) {
                        fun setField(node: AccessibilityNodeInfo, description: String, value: String): Boolean {
                            if (node.className == EditText::class.java.name && node.contentDescription == description) {
                                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
                                val changed = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                                if (description == "New unit price") priceEntered = changed else reasonEntered = changed
                                return changed
                            }
                            for (index in 0 until node.childCount) node.getChild(index)?.let { if (setField(it, description, value)) return true }
                            return false
                        }
                        if (!priceEntered) setField(root, "New unit price", "12.50")
                        if (!reasonEntered) setField(root, "Price correction reason", "Owner approved exception")
                        fun click(node: AccessibilityNodeInfo): Boolean {
                            if (node.text?.toString().equals("Review price", ignoreCase = true)) return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                            for (index in 0 until node.childCount) node.getChild(index)?.let { if (click(it)) return true }
                            return false
                        }
                        reviewClicked = click(root)
                    }
                    if (!reviewClicked) Thread.sleep(100)
                }
            }
            assertTrue("Review price action should be visible after both entries are set", priceEntered && reasonEntered && reviewClicked)
            instrumentation.waitForIdleSync()
            Thread.sleep(300)
            var confirmClicked = false
            repeat(100) {
                if (!confirmClicked) {
                    val root = ui.rootInActiveWindow
                    fun click(node: AccessibilityNodeInfo): Boolean {
                        if (node.text?.toString().equals("Record price change", ignoreCase = true)) return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        for (index in 0 until node.childCount) node.getChild(index)?.let { if (click(it)) return true }
                        return false
                    }
                    if (root != null) confirmClicked = click(root)
                    if (!confirmClicked) Thread.sleep(100)
                }
            }
            assertTrue("Explicit final price-change confirmation should be visible", confirmClicked)
            instrumentation.waitForIdleSync()
            Thread.sleep(300)

            SqliteCounterPersistence(context).use { db ->
                val snapshot = db.load() ?: error("Price-corrected snapshot missing")
                val order = snapshot.orders.single { it.number == 12 }
                val line = order.lines.single { it.productId == "price_chai" }
                assertEquals(originalRevision + 1, order.revision)
                assertEquals(1250, line.unitPricePaise)
                assertEquals(2500, line.amountPaise)
                assertEquals(1000, db.loadProducts().single { it.productId == "price_chai" }.unitPricePaise)
                assertEquals(stockBefore, snapshot.stock)
                assertTrue(snapshot.paymentEntries.none { it.orderNumber == 12 })
                assertTrue(db.loadAuditRecords().any { it.event.contains("order.price_adjusted #12") && it.event.contains("reason=Owner approved exception") && it.actorId == "local-owner" })
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.clear() }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun cashierCanAddConfiguredItemFromOpenOrderDetailsWithoutPostingSaleOrStock() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("chai", "Regular Chai", "Chai", 1000, true, true, true)).contains("Product saved"))
        assertTrue(model.saveProduct(TapriProduct("samosa", "Samosa", "Snacks", 2000, true, false, true)).contains("Product saved"))
        assertTrue(model.apply("detail-add-create", ProposedCommand("create", null, "new order", "chai", 1)).contains("Order #12 created"))
        val originalRevision = model.allOrders().single().revision
        model.close()
        LocalSessionState.establishStaff("detail-cashier", "Detail Cashier", StaffRole.CASHIER)

        val activity = instrumentation.startActivitySync(Intent(context, OrderDetailsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(OrderDetailsActivity.EXTRA_ORDER_NUMBER, 12))
        try {
            var addButton: Button? = null
            instrumentation.runOnMainSync {
                fun visit(view: View) {
                    if (view is Button && view.text.toString() == "Add item to order") addButton = view
                    if (view is ViewGroup) for (index in 0 until view.childCount) visit(view.getChildAt(index))
                }
                visit(activity.findViewById(android.R.id.content))
                assertNotNull("Authenticated cashier should see the open-order add action", addButton)
                addButton!!.performClick()
            }

            val ui = instrumentation.uiAutomation
            fun awaitAndClick(predicate: (String) -> Boolean, description: String) {
                var clicked = false
                var visibleLabels = ""
                repeat(100) {
                    if (!clicked) {
                        val root = ui.rootInActiveWindow
                        fun visit(node: AccessibilityNodeInfo): Boolean {
                            val text = node.text?.toString().orEmpty()
                            if (text.isNotBlank()) visibleLabels += "$text | "
                            if (predicate(text)) {
                                val bounds = android.graphics.Rect()
                                node.getBoundsInScreen(bounds)
                                if (bounds.isEmpty) return false
                                val now = android.os.SystemClock.uptimeMillis()
                                val x = bounds.exactCenterX()
                                val y = bounds.exactCenterY()
                                val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
                                val up = MotionEvent.obtain(now, now + 80, MotionEvent.ACTION_UP, x, y, 0)
                                return try {
                                    ui.injectInputEvent(down, true) && ui.injectInputEvent(up, true)
                                } finally {
                                    down.recycle()
                                    up.recycle()
                                }
                            }
                            for (index in 0 until node.childCount) node.getChild(index)?.let { child -> if (visit(child)) return true }
                            return false
                        }
                        if (root != null) clicked = visit(root)
                        if (!clicked) Thread.sleep(100)
                    }
                }
                assertTrue("Could not click $description; visible labels: $visibleLabels", clicked)
            }
            awaitAndClick({ it.startsWith("Samosa", ignoreCase = true) }, "configured Samosa product")
            awaitAndClick({ it.equals("Add item", ignoreCase = true) }, "add-item confirmation")
            SqliteCounterPersistence(context).use { db ->
                val deadline = android.os.SystemClock.elapsedRealtime() + 10_000
                var snapshot: CounterSnapshot? = null
                while (snapshot == null && android.os.SystemClock.elapsedRealtime() < deadline) {
                    val current = db.load()
                    if (current?.orders?.singleOrNull { it.number == 12 }?.revision == originalRevision + 1) snapshot = current
                    else Thread.sleep(100)
                }
                assertNotNull("Order item change should commit and increment the revision", snapshot)
                val committed = snapshot!!
                val order = committed.orders.single { it.number == 12 }
                assertEquals(originalRevision + 1, order.revision)
                assertEquals(3000, order.lines.sumOf { it.quantity * it.unitPricePaise })
                assertEquals(1, order.lines.single { it.productId == "chai" }.quantity)
                assertEquals(1, order.lines.single { it.productId == "samosa" }.quantity)
                assertFalse(order.salePosted)
                assertTrue(committed.paymentEntries.isEmpty())
                assertTrue(committed.stockMovements.isEmpty())
                assertTrue(db.loadAuditRecords().any { it.event.contains("add #12") && it.actorId == "detail-cashier" })
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.establish("Synthetic test owner") }
            Thread.sleep(250)
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun cataloguePriceMustBeConfirmedAndIsTheSalePriceAfterRestart() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.products().any { it.productId == "cutting_chai" && !it.priceConfirmed })
        assertEquals("Unknown product or quantity.", model.apply("unconfirmed-sale", ProposedCommand("create", null, "create", "cutting_chai", 2)))
        assertTrue(model.saveProduct(TapriProduct("cutting_chai", "Cutting Chai", "Chai", 1275, true, true, true, listOf("cutting", "kadak cutting"))).startsWith("Product saved"))
        val create = model.parse("Naya order, do cutting")
        assertTrue(create != null)
        assertTrue(model.apply("catalog-sale", create!!).contains("Order #12 created"))
        assertEquals(2550, model.allOrders().single().totalPaise)
        model.close()

        val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(1275, reopened.products().single { it.productId == "cutting_chai" }.unitPricePaise)
        assertEquals(2550, reopened.allOrders().single().totalPaise)
        assertEquals("Duplicate command ignored.", reopened.apply("catalog-sale", create))
        reopened.close()
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun catalogueEditorPersistsLowStockThresholdAndAlertReadsIt() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val seed = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(seed.saveProduct(TapriProduct("editor_tea", "Editor Tea", "Chai", 1200, true, false, true)).startsWith("Product saved"))
        assertTrue(seed.confirmOpeningStock("editor_tea", 1, "synthetic editor UI fixture", "editor-ui-stock").contains("1 units"))
        seed.close()

        val activity = instrumentation.startActivitySync(Intent(context, ProductCatalogueActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            var lastTree = "<no active window>"
            fun node(textPrefix: String? = null, hint: String? = null): AccessibilityNodeInfo {
                repeat(80) {
                    var match: AccessibilityNodeInfo? = null
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    val labels = mutableListOf<String>()
                    fun walk(current: AccessibilityNodeInfo) {
                        val text = current.text?.toString().orEmpty()
                        if (text.isNotBlank()) labels += text
                        if (match == null && ((textPrefix != null && text.startsWith(textPrefix, true)) ||
                                (hint != null && current.hintText?.toString() == hint))) match = current
                        for (index in 0 until current.childCount) current.getChild(index)?.let(::walk)
                    }
                    root?.let(::walk)
                    lastTree = labels.joinToString(" | ")
                    match?.let { return it }
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Catalogue UI element not found: text=$textPrefix hint=$hint; current UI=$lastTree")
            }
            assertTrue(node(textPrefix = "Edit Editor Tea").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val thresholdHint = "Low-stock alert threshold in units (optional, 1–100000)"
            val field = node(hint = thresholdHint)
            val args = android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "2")
            }
            assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            assertTrue(node(textPrefix = "Save").performAction(AccessibilityNodeInfo.ACTION_CLICK))

            var rendered = false
            repeat(60) {
                val store = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
                val product = store.products().single { it.productId == "editor_tea" }
                store.close()
                if (product.reorderThreshold == 2) rendered = true
                if (rendered) return@repeat
                Thread.sleep(100)
            }
            assertTrue("Threshold edit should persist in encrypted catalogue", rendered)
            val verify = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            assertEquals(2, verify.products().single { it.productId == "editor_tea" }.reorderThreshold)
            assertEquals(listOf("Editor Tea"), verify.lowStockProducts().map { it.first.name })
            verify.close()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun catalogueUiCreatesConfirmedProductAndQuickSalePostsItsConfiguredPrice() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic connected product workflow owner")
        val catalogue = instrumentation.startActivitySync(
            Intent(context, ProductCatalogueActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        var procurementActivity: ProcurementActivity? = null
        try {
            fun find(text: String? = null, hint: String? = null): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow ?: return null
                fun walk(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    val nodeText = node.text?.toString()
                    if ((text != null && nodeText?.startsWith(text, ignoreCase = true) == true) ||
                        (hint != null && node.hintText?.toString() == hint)) return node
                    for (index in 0 until node.childCount) node.getChild(index)?.let { walk(it)?.let { found -> return found } }
                    return null
                }
                return walk(root)
            }
            fun await(text: String? = null, hint: String? = null): AccessibilityNodeInfo {
                var visible = "<no active window>"
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    find(text, hint)?.let { return it }
                    val labels = mutableListOf<String>()
                    fun collect(node: AccessibilityNodeInfo?) {
                        if (node == null) return
                        val textValue = node.text?.toString().orEmpty()
                        val hintValue = node.hintText?.toString().orEmpty()
                        if (textValue.isNotBlank()) labels += "text=$textValue"
                        if (hintValue.isNotBlank()) labels += "hint=$hintValue"
                        for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
                    }
                    collect(root)
                    visible = labels.joinToString(" | ")
                    root?.let(::scrollActiveWindowForward)
                    Thread.sleep(100)
                }
                throw AssertionError("Catalogue UI element not found: text=$text hint=$hint; visible=$visible")
            }
            fun tap(node: AccessibilityNodeInfo) {
                var target: AccessibilityNodeInfo? = node
                while (target != null) {
                    if (target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                    target = target.parent
                }
                throw AssertionError("Could not activate catalogue control ${node.text}")
            }
            fun set(hint: String, value: String) {
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
                assertTrue("Could not enter $hint", await(hint = hint).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            }

            tap(await(text = "Add product"))
            set("Stable product ID, e.g. bun_maska", "e2e_lemon_chai")
            set("Product name", "E2E Lemon Chai")
            set("Category", "Chai")
            set("Sell / count unit (e.g. cup, bottle, piece, pack)", "cup")
            set("Purchase unit (e.g. carton, dozen, box; blank = same)", "crate")
            set("Base units per purchase unit (1 if same)", "12")
            set("Actual selling price in ₹", "12.50")
            tap(await(text = "I confirm this is the shop's actual price"))
            tap(await(text = "Save"))
            val productLabel = await(text = "E2E Lemon Chai · Chai")
            var productCard: AccessibilityNodeInfo? = productLabel.parent
            var stockAction: AccessibilityNodeInfo? = null
            repeat(5) {
                val parent = productCard ?: return@repeat
                fun findAction(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                    if (node.text?.toString()?.startsWith("Confirm physical opening stock", ignoreCase = true) == true) return node
                    for (index in 0 until node.childCount) node.getChild(index)?.let { findAction(it)?.let { found -> return found } }
                    return null
                }
                if (stockAction == null) stockAction = findAction(parent)
                if (stockAction == null) productCard = parent.parent
            }
            assertNotNull("Could not locate the stock-count action inside E2E Lemon Chai's product card", stockAction)
            tap(stockAction!!)
            set("Physical quantity counted (0 to 100000)", "5")
            set("Count note / reason (at least 4 characters)", "synthetic UI count")
            tap(await(text = "Save physical count"))
            val countDeadline = android.os.SystemClock.elapsedRealtime() + 10_000
            var countSaved = false
            while (!countSaved && android.os.SystemClock.elapsedRealtime() < countDeadline) {
                countSaved = SqliteCounterPersistence(context).use { store ->
                    val current = store.load()
                    current?.stockConfirmedProductIds?.contains("e2e_lemon_chai") == true && current.stock["e2e_lemon_chai"] == 5
                }
                if (!countSaved) Thread.sleep(100)
            }
            val currentLabels = mutableListOf<String>()
            fun collect(node: AccessibilityNodeInfo?) {
                if (node == null) return
                node.text?.toString()?.takeIf(String::isNotBlank)?.let(currentLabels::add)
                for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
            }
            collect(instrumentation.uiAutomation.rootInActiveWindow)
            assertTrue("Catalogue UI physical count should commit durably; UI=${currentLabels.joinToString(" | ")}", countSaved)
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { verified ->
                val product = verified.products().single { it.productId == "e2e_lemon_chai" }
                assertTrue("Catalogue UI should persist the owner's confirmed product price", product.priceConfirmed)
                assertEquals("cup", product.unitLabel)
                assertEquals("crate", product.purchaseUnitLabel)
                assertEquals(12, product.baseUnitsPerPurchaseUnit)
                assertTrue("Catalogue UI should persist the explicit opening-stock confirmation", verified.isStockConfirmed("e2e_lemon_chai"))
                assertEquals(5, verified.stockLevels()["e2e_lemon_chai"])
            }
            tap(await(text = "Edit E2E Lemon Chai"))
            set("Voice/search aliases, comma separated", "lemon, nimbu chai")
            tap(await(text = "Favourite shortcut"))
            tap(await(text = "Save"))
            val editDeadline = android.os.SystemClock.elapsedRealtime() + 10_000
            var aliasSaved = false
            while (!aliasSaved && android.os.SystemClock.elapsedRealtime() < editDeadline) {
                aliasSaved = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { store ->
                    val product = store.products().single { it.productId == "e2e_lemon_chai" }
                    product.aliases == listOf("lemon", "nimbu chai") && product.favorite
                }
                if (!aliasSaved) Thread.sleep(100)
            }
            assertTrue("Catalogue editor alias and favourite changes should persist", aliasSaved)

            procurementActivity = instrumentation.startActivitySync(
                Intent(context, ProcurementActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ) as ProcurementActivity
            tap(await(text = "Add or update supplier"))
            set("Stable ID (e.g. local_dealer)", "e2e_crate_dealer")
            set("Supplier / dealer name", "E2E Crate Dealer")
            tap(await(text = "Save supplier"))
            tap(await(text = "Record direct stock receipt"))
            tap(await(text = "Coffee (coffee)"))
            tap(await(text = "E2E Lemon Chai (e2e_lemon_chai)"))
            set("Received quantity in crate", "2")
            set("Cost per cup in ₹ (integer paise)", "1.25")
            tap(await(text = "Post receipt"))

            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { received ->
                assertEquals(29, received.stockLevels()["e2e_lemon_chai"])
                assertEquals(3000L, received.supplierPayablePaise("e2e_crate_dealer"))
                assertEquals(24, received.stockMovements().single { it.reason == "purchase_receipt" }.quantityDelta)
                assertTrue(received.auditEvents().any { it.contains("purchase_units=e2e_lemon_chai:2:crate:12:24:cup") })
            }
            instrumentation.runOnMainSync { procurementActivity?.finish() }
            instrumentation.waitForIdleSync()
            Thread.sleep(300)
        } finally {
            instrumentation.runOnMainSync { procurementActivity?.finish(); catalogue.finish() }
            instrumentation.waitForIdleSync()
            Thread.sleep(300)
        }

        val sale = instrumentation.startActivitySync(Intent(context, QuickSaleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitSaleNode(prefix: String): AccessibilityNodeInfo {
                var labels = "<no window>"
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    val foundLabels = mutableListOf<String>()
                    fun walk(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (node == null) return null
                        node.text?.toString()?.takeIf(String::isNotBlank)?.let(foundLabels::add)
                        if (node.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) return node
                        for (index in 0 until node.childCount) node.getChild(index)?.let { walk(it)?.let { found -> return found } }
                        return null
                    }
                    walk(root)?.let { return it }
                    labels = foundLabels.joinToString(" | ")
                    Thread.sleep(100)
                }
                throw AssertionError("Quick Sale UI element not found: $prefix; visible labels=$labels")
            }
            fun tapSale(prefix: String) {
                assertTrue("Could not activate Quick Sale control: $prefix", awaitSaleNode(prefix).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            val search = awaitSaleNode("Search product, category or alias")
            val searchArgs = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "nimbu")
            }
            assertTrue("Quick Sale should accept product alias search", search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, searchArgs))
            tapSale("E2E Lemon Chai")
            awaitSaleNode("1 cup × E2E Lemon Chai")
            tapSale("Checkout")
            awaitSaleNode("Record payment")
            tapSale("Cash received")
            val deadline = android.os.SystemClock.elapsedRealtime() + 10_000
            var saved: CounterSnapshot? = null
            while (saved == null && android.os.SystemClock.elapsedRealtime() < deadline) {
                val current = SqliteCounterPersistence(context).use { it.load() }
                if (current?.orders?.any { it.lines.any { line -> line.productId == "e2e_lemon_chai" } } == true) saved = current
                else Thread.sleep(100)
            }
            assertNotNull("Quick Sale should commit the catalogue product at its approved price", saved)
            val snapshot = saved!!
            val order = snapshot.orders.single { it.lines.any { line -> line.productId == "e2e_lemon_chai" } }
            assertEquals(1250, order.lines.sumOf { it.quantity * it.unitPricePaise })
            assertEquals(Payment.STAFF_DECLARED, order.payment)
            assertEquals(28, snapshot.stock.getValue("e2e_lemon_chai"))
            assertEquals("staff_declared", snapshot.paymentEntries.single { it.orderNumber == order.number && it.method == "cash" }.status)
            assertTrue(snapshot.auditEvents.any { it.contains("e2e_lemon_chai") })
            assertEquals(3000L, snapshot.purchaseReceipts.single { it.supplierId == "e2e_crate_dealer" }.totalPaise)
            assertTrue(snapshot.stockMovements.any { it.productId == "e2e_lemon_chai" && it.reason == "quick_sale" && it.quantityDelta == -1 && it.orderNumber == order.number })
            assertTrue(snapshot.stockMovements.any { it.productId == "e2e_lemon_chai" && it.reason == "purchase_receipt" && it.quantityDelta == 24 })
        } finally {
            instrumentation.runOnMainSync { sale.finish() }
            LocalSessionState.clear()
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun syncAcknowledgementAndConflictAreDurableAndCursorNeverSkipsConflict() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("sync_tea", "Sync Tea", "Chai", 1000, true, false, true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("sync_tea", 20, "synthetic sync fixture", "sync-stock-opening").contains("20 units"))
        assertTrue(model.quickSale(listOf("sync_tea" to 1), "cash", commandId = "sync-first-sale").startsWith("Quick sale"))
        assertTrue(model.quickSale(listOf("sync_tea" to 1), "cash", commandId = "sync-second-sale").startsWith("Quick sale"))
        assertTrue(model.quickSale(listOf("sync_tea" to 1), "cash", commandId = "sync-third-sale").startsWith("Quick sale"))
        model.close()
        val pendingBefore = SqliteCounterPersistence(context).use { it.loadPendingSyncEvents(10) }
        assertEquals(5, pendingBefore.size)
        SqliteCounterPersistence(context).use { assertEquals(0L, it.loadSyncCursor()) }

        // Simulate a real v19 file: retain all records but remove later v20/v21 columns and tables.
        SqliteCounterPersistence(context).use { legacy ->
            legacy.writableDatabase.execSQL("ALTER TABLE sync_outbox DROP COLUMN server_revision")
            legacy.writableDatabase.version = 19
        }
        val upgraded = SqliteCounterPersistence(context)
        val afterMigration = upgraded.loadPendingSyncEvents(10)
        assertEquals(5, afterMigration.size)
        assertEquals(pendingBefore.map { it.eventId }, afterMigration.map { it.eventId })
        assertEquals(0L, upgraded.loadSyncCursor())
        val first = afterMigration.first()
        assertFalse("Out-of-order server responses must not acknowledge past the queue head.",
            upgraded.recordSyncOutcome(afterMigration[1].eventId, "accepted", 1L))
        assertTrue(upgraded.recordSyncOutcome(first.eventId, "accepted", 1L))
        assertTrue(upgraded.recordSyncOutcome(first.eventId, "duplicate", 1L))
        assertFalse(upgraded.recordSyncOutcome(first.eventId, "accepted", 2L))
        assertEquals(1L, upgraded.loadSyncCursor())
        assertEquals(afterMigration.drop(1).map { it.eventId }, upgraded.loadPendingSyncEvents(10).map { it.eventId })

        val conflictEvent = afterMigration[1]
        assertTrue(upgraded.recordSyncOutcome(conflictEvent.eventId, "conflict", 5L))
        assertTrue(upgraded.recordSyncOutcome(conflictEvent.eventId, "conflict", 5L))
        assertEquals(1L, upgraded.loadSyncCursor())
        assertTrue(upgraded.loadPendingSyncEvents(10).isEmpty())
        upgraded.close()

        SqliteCounterPersistence(context).use { verify ->
            assertEquals("acknowledged", verify.writableDatabase.rawQuery("SELECT status FROM sync_outbox WHERE event_id=?", arrayOf(first.eventId)).use { it.moveToFirst(); it.getString(0) })
            assertEquals("conflict", verify.writableDatabase.rawQuery("SELECT status FROM sync_outbox WHERE event_id=?", arrayOf(conflictEvent.eventId)).use { it.moveToFirst(); it.getString(0) })
            assertEquals(5L, verify.writableDatabase.rawQuery("SELECT server_revision FROM sync_outbox WHERE event_id=?", arrayOf(conflictEvent.eventId)).use { it.moveToFirst(); it.getLong(0) })
            afterMigration.drop(2).forEach { queued ->
                assertEquals("pending", verify.writableDatabase.rawQuery("SELECT status FROM sync_outbox WHERE event_id=?", arrayOf(queued.eventId)).use { it.moveToFirst(); it.getString(0) })
            }
        }
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun quickSaleAtomicallyPostsStockAndDeclaredTenderThenRejectsDuplicate() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        model.saveProduct(TapriProduct("cutting_chai", "Cutting Chai", "Chai", 1250, true, true, true))
        assertTrue(model.confirmOpeningStock("cutting_chai", 100, "synthetic initial count", "quick-stock-opening").contains("100 units"))
        val result = model.quickSale(listOf("cutting_chai" to 2), "cash", commandId = "quick-cash-once")
        assertTrue(result.startsWith("Quick sale"))
        assertEquals(1, model.allOrders().size)
        assertEquals(2500, model.allOrders().single().salePaise)
        assertEquals(Payment.STAFF_DECLARED, model.allOrders().single().payment)
        assertEquals(98, model.stockLevels()["cutting_chai"])
        assertEquals(-2, model.stockMovements().single { it.reason == "quick_sale" }.quantityDelta)
        val outboxStore = SqliteCounterPersistence(context)
        outboxStore.readableDatabase.rawQuery("SELECT event_id,command_id,status,payload_version,payload_json,blocked_reason FROM sync_outbox WHERE command_id=?", arrayOf("quick-cash-once")).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(java.util.UUID.fromString(cursor.getString(0)).toString(), cursor.getString(0))
            assertEquals("quick-cash-once", cursor.getString(1))
            assertEquals("pending", cursor.getString(2))
            assertEquals(1, cursor.getInt(3))
            assertNull(cursor.getString(5))
            val payload = org.json.JSONObject(cursor.getString(4))
            assertEquals("projection_delta.v1", payload.getString("kind"))
            assertEquals(98, payload.getJSONArray("stock").getJSONObject(0).getInt("quantity"))
            assertEquals(2500, payload.getJSONArray("orders").getJSONObject(0).getInt("paidPaise"))
            assertEquals("staff_declared", payload.getJSONArray("paymentEntries").getJSONObject(0).getString("status"))
            assertFalse(cursor.getString(4).contains("Cutting Chai"))
            assertFalse(cursor.getString(4).contains("audit"))
        }
        outboxStore.close()
        assertEquals("Duplicate command ignored.", model.quickSale(listOf("cutting_chai" to 2), "cash", commandId = "quick-cash-once"))
        assertEquals(1, model.paymentHistory().count { it.kind == "order_collection" })
        assertTrue(model.quickSale(listOf("cutting_chai" to 1), "upi_pending", commandId = "quick-upi-pending").startsWith("Quick sale"))
        assertEquals(Payment.UPI_PENDING, model.allOrders().first { it.number == 13 }.payment)
        assertEquals(0, model.allOrders().first { it.number == 13 }.paidPaise)
        assertTrue(model.quickSale(listOf("cutting_chai" to 2), "udhar", "customer-demo", "quick-udhar").startsWith("Quick sale"))
        assertEquals(2500, model.creditBalance("customer-demo"))
        assertEquals(95, model.stockLevels()["cutting_chai"])
        val summary = model.localBusinessSummary()
        assertEquals(6250L, summary.recordedSalesPaise)
        assertEquals(2500L, summary.cashRecordedPaise)
        assertEquals(1250L, summary.upiPendingPaise)
        assertEquals(2500L, summary.customerReceivablePaise)
        assertEquals(0, summary.openOrderCount)
        assertEquals(1, summary.productCount)
        assertEquals(1, summary.stockConfirmedProductCount)
        model.close()
        val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(3, reopened.allOrders().size)
        assertEquals(95, reopened.stockLevels()["cutting_chai"])
        assertEquals("staff_declared", reopened.paymentHistory().single { it.method == "cash" }.status)
        assertEquals("pending", reopened.paymentHistory().single { it.method == "upi" }.status)
        assertEquals(2500, reopened.creditBalance("customer-demo"))
        assertEquals("Duplicate command ignored.", reopened.quickSale(listOf("cutting_chai" to 2), "cash", commandId = "quick-cash-once"))
        reopened.close()
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun quickSaleUdharSelectsSavedCustomerInsteadOfTypingAnAccountId() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val setup = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(setup.saveProduct(TapriProduct("udhar_tea", "Tea", "Chai", 1000, priceConfirmed = true)).contains("Product saved"))
        assertTrue(setup.confirmOpeningStock("udhar_tea", 10, "Customer picker UI synthetic count", "picker-stock").contains("10 units"))
        assertTrue(setup.saveCustomerProfile(CustomerProfile("cust-asha", "Asha")).contains("profile saved"))
        assertTrue(setup.quickSale(listOf("udhar_tea" to 1), "udhar", "legacy-customer", "picker-legacy-credit").startsWith("Quick sale"))
        setup.close()

        val activity = instrumentation.startActivitySync(Intent(context, QuickSaleActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitNode(prefix: String): AccessibilityNodeInfo {
                repeat(80) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (node == null) return null
                        if (node.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) {
                            return AccessibilityNodeInfo.obtain(node)
                        }
                        for (index in 0 until node.childCount) {
                            val child = node.getChild(index) ?: continue
                            val match = try { find(child) } finally { child.recycle() }
                            if (match != null) return match
                        }
                        return null
                    }
                    val match = try { find(root) } finally { root?.recycle() }
                    match?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("UI item not found: $prefix")
            }
            fun click(prefix: String) {
                val node = awaitNode(prefix)
                try {
                    val bounds = android.graphics.Rect()
                    node.getBoundsInScreen(bounds)
                    assertTrue("UI control has no visible bounds: $prefix", !bounds.isEmpty)
                    val automation = instrumentation.uiAutomation
                    val now = android.os.SystemClock.uptimeMillis()
                    val x = bounds.exactCenterX()
                    val y = bounds.exactCenterY()
                    val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
                    val up = MotionEvent.obtain(now, now + 80, MotionEvent.ACTION_UP, x, y, 0)
                    try {
                        assertTrue("Could not tap UI control: $prefix", automation.injectInputEvent(down, true))
                        assertTrue("Could not release tap: $prefix", automation.injectInputEvent(up, true))
                    } finally {
                        down.recycle()
                        up.recycle()
                    }
                } finally {
                    node.recycle()
                }
            }

            click("Tea")
            click("Checkout")
            click("Udhar")
            val selected = awaitNode("Asha")
            try {
                assertTrue("Saved customer option should be selectable", selected.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            } finally {
                selected.recycle()
            }

            val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val order = reopened.allOrders().maxByOrNull { it.number }
            assertNotNull("Quick Sale should commit the selected Udhar sale", order)
            assertEquals(Payment.CREDIT, order!!.payment)
            assertEquals("cust-asha", reopened.customerCredits().last().customerId)
            assertEquals(8, reopened.stockLevels()["udhar_tea"])
            reopened.close()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun quickSaleCanCreateCustomerProfileAndContinueUdharCheckout() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic CT-21 Quick Sale Owner")
        val setup = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(setup.saveProduct(TapriProduct("ct21_new_profile_tea", "Profile Link Tea", "Chai", 1250, priceConfirmed = true)).contains("Product saved"))
        assertTrue(setup.confirmOpeningStock("ct21_new_profile_tea", 5, "synthetic customer-link checkout", "ct21-new-profile-stock").contains("5 units"))
        setup.close()

        val sale = instrumentation.startActivitySync(Intent(context, QuickSaleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var directory: Activity? = null
        try {
            fun node(prefix: String): AccessibilityNodeInfo {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(current: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (current == null) return null
                        if (current.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) return AccessibilityNodeInfo.obtain(current)
                        for (index in 0 until current.childCount) current.getChild(index)?.let { child ->
                            val found = try { find(child) } finally { child.recycle() }
                            if (found != null) return found
                        }
                        return null
                    }
                    val found = try { find(root) } finally { root?.recycle() }
                    found?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("CT-21 Quick Sale UI element not found: $prefix")
            }
            fun click(prefix: String) {
                val target = node(prefix)
                try { assertTrue("Unable to select $prefix", target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) }
                finally { target.recycle() }
            }
            fun enter(hint: String, value: String) {
                val target = node(hint)
                try {
                    assertTrue("Unable to enter $hint", target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                    }))
                } finally { target.recycle() }
            }

            click("Profile Link Tea")
            click("Checkout")
            click("Udhar")
            val directoryMonitor = instrumentation.addMonitor(CustomerCreditActivity::class.java.name, null, false)
            click("Open customer directory")
            directory = instrumentation.waitForMonitorWithTimeout(directoryMonitor, 5_000) as? CustomerCreditActivity
            assertNotNull("Quick Sale should open the customer directory", directory)
            click("Add customer")
            click("Create new customer")
            enter("Customer name", "Counter Udhar Customer")
            click("Save profile")
            click("Back")

            val profileStore = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val profile = profileStore.customerProfiles().single()
            assertEquals("Counter Udhar Customer", profile.displayName)
            assertTrue(profile.customerId.startsWith("cust-"))
            profileStore.close()

            click("Checkout")
            click("Udhar")
            click("Counter Udhar Customer")
            val saved = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            try {
                val order = saved.allOrders().single()
                assertEquals(1250, order.salePaise)
                assertEquals(Payment.CREDIT, order.payment)
                assertEquals(profile.customerId, saved.customerCredits().single().customerId)
                assertEquals(1250, saved.creditBalance(profile.customerId))
                assertEquals(4, saved.stockLevels()["ct21_new_profile_tea"])
                assertEquals("receivable", saved.paymentHistory().single().status)
            } finally { saved.close() }
        } finally {
            instrumentation.runOnMainSync { directory?.finish(); sale.finish(); LocalSessionState.clear() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun paymentUiRecordsUdharAgainstSavedCustomerProfile() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic CT-10 Payment Owner")
        val seed = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(seed.saveProduct(TapriProduct("ct10_profile_tea", "CT10 Profile Tea", "Chai", 1800, priceConfirmed = true)).contains("Product saved"))
        assertTrue(seed.confirmOpeningStock("ct10_profile_tea", 3, "synthetic CT-10 payment", "ct10-profile-stock").contains("3 units"))
        assertTrue(seed.saveCustomerProfile(CustomerProfile("ct10-profile-customer", "Payment Customer")).contains("profile saved"))
        val draft = seed.apply("ct10-profile-order", ProposedCommand("create", null, "Synthetic payment due", "ct10_profile_tea", 1))
        assertTrue(draft.startsWith("Order #"))
        val orderNumber = seed.allOrders().single().number
        assertTrue(seed.apply("ct10-profile-ready", ProposedCommand("ready", orderNumber, "Ready")).contains("ready"))
        assertTrue(seed.apply("ct10-profile-given", ProposedCommand("given", orderNumber, "Given")).contains("given"))
        seed.close()
        val activity = instrumentation.startActivitySync(Intent(context, PaymentActivity::class.java)
            .putExtra(PaymentActivity.EXTRA_ORDER_NUMBER, orderNumber).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun node(prefix: String): AccessibilityNodeInfo {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(current: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (current == null) return null
                        if (current.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) return AccessibilityNodeInfo.obtain(current)
                        for (index in 0 until current.childCount) current.getChild(index)?.let { child ->
                            val found = try { find(child) } finally { child.recycle() }
                            if (found != null) return found
                        }
                        return null
                    }
                    val found = try { find(root) } finally { root?.recycle() }
                    found?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Payment UI element not found: $prefix")
            }
            fun click(prefix: String) {
                val target = node(prefix)
                try { assertTrue("Unable to select $prefix", target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) }
                finally { target.recycle() }
            }
            fun enterAmount(value: String) {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(current: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (current == null) return null
                        if (current.className?.toString() == EditText::class.java.name) return AccessibilityNodeInfo.obtain(current)
                        for (index in 0 until current.childCount) current.getChild(index)?.let { child ->
                            val found = try { find(child) } finally { child.recycle() }
                            if (found != null) return found
                        }
                        return null
                    }
                    val field = try { find(root) } finally { root?.recycle() }
                    if (field != null) {
                        try { assertTrue("Udhar amount should be editable", field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                        })) } finally { field.recycle() }
                        return
                    }
                    Thread.sleep(100)
                }
                throw AssertionError("Payment Udhar amount field was not shown")
            }
            click("Record Udhar for existing customer ID")
            click("Payment Customer")
            enterAmount("7.25")
            click("Continue")
            val visible = mutableListOf<String>()
            instrumentation.runOnMainSync {
                fun collect(view: View) {
                    if (view is TextView) visible += view.text.toString()
                    if (view is ViewGroup) for (index in 0 until view.childCount) view.getChildAt(index)?.let(::collect)
                }
                collect(activity.findViewById(android.R.id.content))
            }
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            val saved = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            try {
                val order = saved.allOrders().single()
                assertEquals("Payment UI result: $visible; order=$order; entries=${saved.paymentHistory()}", 725, order.creditPaise)
                assertEquals(1075, order.duePaise)
                assertEquals(Payment.CREDIT, order.payment)
                assertEquals(725, order.creditPaise)
                assertEquals(725, saved.creditBalance("ct10-profile-customer"))
                val receivable = saved.paymentHistory().single { it.status == "receivable" }
                assertEquals("ct10-profile-customer", receivable.customerId)
                assertEquals(725, receivable.amountPaise)
                assertEquals(2, saved.stockLevels()["ct10_profile_tea"])
                assertEquals(1, saved.stockMovements().count { it.reason == "sale_handover" })
            } finally { saved.close() }
        } finally {
            instrumentation.runOnMainSync { activity.finish(); LocalSessionState.clear() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun paymentCanCreateProfileAndRecordUdharAfterReturningFromDirectory() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        LocalSessionState.establish("Synthetic CT-10 New Customer Owner")
        val seed = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(seed.saveProduct(TapriProduct("ct10_new_profile_tea", "CT10 New Profile Tea", "Chai", 1250, priceConfirmed = true)).contains("Product saved"))
        assertTrue(seed.confirmOpeningStock("ct10_new_profile_tea", 2, "synthetic new-profile payment", "ct10-new-profile-stock").contains("2 units"))
        val draft = seed.apply("ct10-new-profile-order", ProposedCommand("create", null, "Synthetic payment due", "ct10_new_profile_tea", 1))
        assertTrue(draft.startsWith("Order #"))
        val orderNumber = seed.allOrders().single().number
        assertTrue(seed.apply("ct10-new-profile-ready", ProposedCommand("ready", orderNumber, "Ready")).contains("ready"))
        assertTrue(seed.apply("ct10-new-profile-given", ProposedCommand("given", orderNumber, "Given")).contains("given"))
        seed.close()
        val activity = instrumentation.startActivitySync(Intent(context, PaymentActivity::class.java)
            .putExtra(PaymentActivity.EXTRA_ORDER_NUMBER, orderNumber).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        var directory: CustomerCreditActivity? = null
        try {
            fun node(prefix: String): AccessibilityNodeInfo {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(current: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (current == null) return null
                        if (current.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) return AccessibilityNodeInfo.obtain(current)
                        for (index in 0 until current.childCount) current.getChild(index)?.let { child ->
                            val found = try { find(child) } finally { child.recycle() }
                            if (found != null) return found
                        }
                        return null
                    }
                    val found = try { find(root) } finally { root?.recycle() }
                    found?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Payment customer-create UI element not found: $prefix")
            }
            fun click(prefix: String) {
                val target = node(prefix)
                try { assertTrue("Unable to select $prefix", target.performAction(AccessibilityNodeInfo.ACTION_CLICK)) }
                finally { target.recycle() }
            }
            fun enter(hint: String, value: String) {
                val target = node(hint)
                try { assertTrue("Unable to enter $hint", target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                })) } finally { target.recycle() }
            }
            val monitor = instrumentation.addMonitor(CustomerCreditActivity::class.java.name, null, false)
            click("Record Udhar for existing customer ID")
            click("Open customer directory")
            directory = instrumentation.waitForMonitorWithTimeout(monitor, 5_000) as? CustomerCreditActivity
            assertNotNull("Payment should route to the customer directory", directory)
            click("Add customer")
            click("Create new customer")
            enter("Customer name", "Payment Directory Customer")
            click("Save profile")
            click("Back")

            val profileStore = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val profile = profileStore.customerProfiles().single()
            assertEquals("Payment Directory Customer", profile.displayName)
            assertTrue(profile.customerId.startsWith("cust-"))
            profileStore.close()

            click("Record Udhar for existing customer ID")
            click("Payment Directory Customer")
            click("Continue")
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            val saved = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            try {
                val order = saved.allOrders().single()
                assertEquals(1250, order.creditPaise)
                assertEquals(0, order.duePaise)
                assertEquals(1250, saved.creditBalance(profile.customerId))
                val receivable = saved.paymentHistory().single { it.status == "receivable" }
                assertEquals(profile.customerId, receivable.customerId)
                assertEquals(1250, receivable.amountPaise)
                assertEquals(1, saved.stockMovements().count { it.orderNumber == orderNumber && it.reason == "sale_handover" })
                assertEquals(1, saved.stockLevels()["ct10_new_profile_tea"])
            } finally { saved.close() }
        } finally {
            instrumentation.runOnMainSync { directory?.finish(); activity.finish(); LocalSessionState.clear() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun quickSaleUiRecordsCashAndUpiPendingAsDifferentPaymentStates() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val setup = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(setup.saveProduct(TapriProduct("ui_quick_tea", "Tea", "Chai", 1500, priceConfirmed = true, unitLabel = "cup")).contains("Product saved"))
        assertTrue(setup.confirmOpeningStock("ui_quick_tea", 5, "Synthetic Quick Sale UI tender test", "ui-quick-stock").contains("5 cup"))
        setup.close()

        val detailMonitor = Instrumentation.ActivityMonitor(OrderDetailsActivity::class.java.name, null, false)
        instrumentation.addMonitor(detailMonitor)
        val activity = instrumentation.startActivitySync(Intent(context, QuickSaleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitNode(prefix: String): AccessibilityNodeInfo {
                repeat(80) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (node == null) return null
                        if (node.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) return node
                        for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
                        return null
                    }
                    find(root)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("UI item not found: $prefix")
            }
            fun click(prefix: String) {
                assertTrue("Could not activate UI control: $prefix", awaitNode(prefix).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }

            click("Tea")
            assertTrue("Quick Sale should use the configured base unit in the cart", awaitNode("Tea · quantity 1 cup").text.toString().contains("1 cup"))
            click("Checkout")
            click("Cash received")
            assertTrue("The sale receipt should preserve the configured base unit", awaitNode("1 cup × Tea").text.toString().contains("cup"))
            assertTrue("The on-screen receipt should distinguish staff-declared cash", awaitNode("Cash recorded · staff-declared · ₹15.00").text.toString().contains("staff-declared"))
            click("Tea")
            click("Checkout")
            click("UPI pending")
            assertTrue("The receipt must not present pending UPI as verified", awaitNode("UPI pending · not verified · ₹15.00").text.toString().contains("not verified"))

            val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val orders = reopened.allOrders().sortedBy { it.number }
            assertEquals(2, orders.size)
            assertEquals(Payment.STAFF_DECLARED, orders[0].payment)
            assertEquals(1500, orders[0].paidPaise)
            assertEquals(Payment.UPI_PENDING, orders[1].payment)
            assertEquals(0, orders[1].paidPaise)
            assertEquals(3, reopened.stockLevels()["ui_quick_tea"])
            assertEquals("staff_declared", reopened.paymentHistory().single { it.method == "cash" }.status)
            assertEquals("pending", reopened.paymentHistory().single { it.method == "upi" }.status)
            reopened.close()
            val latestOrderNumber = orders.last().number
            click("Open order #$latestOrderNumber")
            val details = detailMonitor.waitForActivityWithTimeout(15_000) as? OrderDetailsActivity
            assertNotNull("Receipt action should open the persisted order detail", details)
            assertTrue("Order detail should show the receipt's order number", awaitNode("Order #$latestOrderNumber").text.toString().contains("#$latestOrderNumber"))
        } finally {
            instrumentation.removeMonitor(detailMonitor)
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun repeatLastSaleStagesCurrentCatalogueDraftWithoutPostingSecondSale() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
            assertTrue(model.saveProduct(TapriProduct("repeat_ui_tea", "Repeat Tea", "Chai", 1200, priceConfirmed = true)).startsWith("Product saved"))
            assertTrue(model.confirmOpeningStock("repeat_ui_tea", 8, "synthetic repeat-sale baseline", "repeat-ui-stock").contains("8 units"))
            assertTrue(model.quickSale(listOf("repeat_ui_tea" to 2), "cash", commandId = "repeat-ui-original-sale").startsWith("Quick sale"))
        }
        val before = SqliteCounterPersistence(context).use { it.load() ?: error("Original sale was not persisted") }
        val activity = instrumentation.startActivitySync(Intent(context, QuickSaleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitNode(textPrefix: String): AccessibilityNodeInfo {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (node == null) return null
                        if (node.text?.toString()?.startsWith(textPrefix, ignoreCase = true) == true) return node
                        for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
                        return null
                    }
                    find(root)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Quick Sale node not found: $textPrefix")
            }
            fun click(textPrefix: String) = assertTrue("Could not click $textPrefix", awaitNode(textPrefix).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            click("Repeat last completed sale")
            click("Add to current order")
            assertTrue("Repeated sale should be staged as an editable draft", awaitNode("2 units × Repeat Tea").text.toString().contains("2 units × Repeat Tea"))
            val after = SqliteCounterPersistence(context).use { it.load() ?: error("Staging repeat sale removed persisted data") }
            assertEquals("Draft staging must not commit an extra order or payment", before, after)
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun quickSaleSplitTenderFlowsThroughCustomerRepaymentAndReconcilesBalance() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val setup = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(setup.saveProduct(TapriProduct("split_ui_tea", "Split Tea", "Chai", 1500, priceConfirmed = true)).contains("Product saved"))
        assertTrue(setup.confirmOpeningStock("split_ui_tea", 3, "Synthetic Quick Sale split tender", "split-ui-stock").contains("3 units"))
        assertTrue(setup.saveCustomerProfile(CustomerProfile("split_ui_ravi", "Ravi")).contains("profile saved"))
        setup.close()

        val activity = instrumentation.startActivitySync(Intent(context, QuickSaleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitNode(prefix: String? = null, className: String? = null): AccessibilityNodeInfo {
                repeat(80) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (node == null) return null
                        if ((prefix == null || node.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) &&
                            (className == null || node.className?.toString() == className)) return node
                        for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
                        return null
                    }
                    find(root)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("UI item not found: ${prefix ?: className}")
            }
            fun click(prefix: String) {
                assertTrue("Could not activate UI control: $prefix", awaitNode(prefix = prefix).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }

            click("Split Tea")
            click("Checkout")
            click("Split cash + Udhar")
            val amount = awaitNode(className = EditText::class.java.name)
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "5") }
            assertTrue("Cash split amount should be editable", amount.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
            click("Choose customer")
            assertTrue("Saved customer should be selectable", awaitNode(prefix = "Ravi").performAction(AccessibilityNodeInfo.ACTION_CLICK))

            val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val order = reopened.allOrders().single()
            assertEquals(1500, order.salePaise)
            assertEquals(500, order.paidPaise)
            assertEquals(1000, order.creditPaise)
            assertEquals(0, order.duePaise)
            assertEquals(Payment.SPLIT, order.payment)
            assertEquals("split_ui_ravi", reopened.customerCredits().single().customerId)
            assertEquals(1000, reopened.creditBalance("split_ui_ravi"))
            assertEquals(2, reopened.paymentHistory().count { it.orderNumber == order.number })
            assertEquals("staff_declared", reopened.paymentHistory().single { it.method == "cash" }.status)
            assertEquals("receivable", reopened.paymentHistory().single { it.method == "udhar" }.status)
            assertEquals(2, reopened.stockLevels()["split_ui_tea"])
            reopened.close()

            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            val customerActivity = instrumentation.startActivitySync(Intent(context, CustomerCreditActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            try {
                fun awaitCustomerNode(prefix: String? = null, hint: String? = null, containsText: String? = null): AccessibilityNodeInfo {
                    repeat(100) {
                        val root = instrumentation.uiAutomation.rootInActiveWindow
                        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                            if (node == null) return null
                            val text = node.text?.toString().orEmpty()
                            if ((prefix == null || text.startsWith(prefix, ignoreCase = true)) &&
                                (containsText == null || text.contains(containsText, ignoreCase = true)) &&
                                (hint == null || node.hintText?.toString()?.startsWith(hint, ignoreCase = true) == true)) return node
                            for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
                            return null
                        }
                        find(root)?.let { return it }
                        Thread.sleep(100)
                    }
                    throw AssertionError("Customer repayment control not found: ${prefix ?: containsText ?: hint}")
                }
                fun clickCustomer(prefix: String) = assertTrue("Could not tap $prefix", awaitCustomerNode(prefix = prefix).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                clickCustomer("Record repayment")
                clickCustomer("UPI (staff-declared, not verified)")
                val repaymentAmount = awaitCustomerNode(hint = "UPI (staff-declared; not provider-verified) amount in rupees")
                assertTrue("Repayment amount should accept entry", repaymentAmount.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                assertTrue("Repayment amount should save text", repaymentAmount.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "4.00")
                }))
                clickCustomer("Record repayment")
                assertNotNull("A repayment should display its allocation receipt", awaitCustomerNode(prefix = "Repayment recorded"))
                assertNotNull("Receipt should identify the saved customer by name", awaitCustomerNode(containsText = "Customer: Ravi"))
                assertNotNull("Receipt should retain explicit UPI evidence limits", awaitCustomerNode(containsText = "Staff-declared UPI"))
                assertNotNull("Receipt should identify the credit order allocation", awaitCustomerNode(containsText = "Order #12: ₹4.00"))
                clickCustomer("Done")

                var afterRepayment: CounterModel? = null
                for (attempt in 0 until 100) {
                    val current = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
                    if (current.creditBalance("split_ui_ravi") == 600 && current.paymentHistory().count { it.kind == "customer_repayment" } == 1) {
                        afterRepayment = current
                        break
                    }
                    current.close()
                    Thread.sleep(100)
                }
                assertNotNull("Customer repayment should be persisted after the UI confirms it", afterRepayment)
                val reconciled = afterRepayment!!
                val settledOrder = reconciled.allOrders().single()
                assertEquals("Order credit tracks the outstanding receivable after repayment", 600, settledOrder.creditPaise)
                assertEquals(0, settledOrder.duePaise)
                assertEquals(600, reconciled.creditBalance("split_ui_ravi"))
                assertEquals(2, reconciled.stockLevels()["split_ui_tea"])
                assertEquals(1500L, reconciled.localBusinessSummary().recordedSalesPaise)
                assertEquals("UPI repayment must not inflate the physical cash drawer", 500L, reconciled.localBusinessSummary().cashRecordedPaise)
                assertEquals(600L, reconciled.localBusinessSummary().customerReceivablePaise)
                assertEquals(1, reconciled.paymentHistory().count { it.kind == "customer_repayment" && it.customerId == "split_ui_ravi" && it.amountPaise == 400 && it.method == "upi" && it.status == "staff_declared" })
                assertTrue(reconciled.auditEvents().any { it.contains("customer.credit_repaid split_ui_ravi 400p") })
                reconciled.close()
            } finally {
                instrumentation.runOnMainSync { customerActivity.finish() }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun liveOrdersUdharSelectsSavedCustomerAndSettlesOrderDue() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val setup = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(setup.saveProduct(TapriProduct("live_udhar_tea", "Tea", "Chai", 1200, priceConfirmed = true)).contains("Product saved"))
        assertTrue(setup.confirmOpeningStock("live_udhar_tea", 4, "Synthetic Live Orders picker count", "live-picker-stock").contains("4 units"))
        assertTrue(setup.saveCustomerProfile(CustomerProfile("cust_live_asha", "Asha" )).contains("profile saved"))
        assertTrue(setup.apply("live-picker-create", ProposedCommand("create", null, "Create synthetic order", "live_udhar_tea", 1)).contains("Order #"))
        val order = setup.allOrders().single()
        assertTrue(setup.apply("live-picker-ready", ProposedCommand("ready", order.number, "Mark ready", expectedRevision = order.revision)).contains("ready"))
        val ready = setup.allOrders().single()
        assertTrue(setup.apply("live-picker-given", ProposedCommand("given", ready.number, "Hand over", expectedRevision = ready.revision)).contains("sale recorded"))
        setup.close()

        val activity = instrumentation.startActivitySync(Intent(context, LiveOrdersActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitNode(prefix: String): AccessibilityNodeInfo {
                repeat(80) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (node == null) return null
                        if (node.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) return node
                        for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
                        return null
                    }
                    find(root)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("UI item not found: $prefix")
            }
            fun click(prefix: String) {
                assertTrue("Could not activate UI control: $prefix", awaitNode(prefix).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            }
            click("Record Udhar")
            assertTrue("Saved customer option should be selectable", awaitNode("Asha").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            click("Save credit")

            var creditedOrder: CounterOrder? = null
            for (attempt in 0 until 100) {
                CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                    val current = model.allOrders().single()
                    if (current.payment == Payment.CREDIT) creditedOrder = current
                }
                if (creditedOrder != null) break
                Thread.sleep(100)
            }
            assertNotNull("Credit entry should be durably posted before the order is read", creditedOrder)
            val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            val savedOrder = reopened.allOrders().single()
            assertEquals(Payment.CREDIT, savedOrder.payment)
            assertEquals("cust_live_asha", reopened.customerCredits().single().customerId)
            assertEquals(0, savedOrder.duePaise)
            assertEquals(3, reopened.stockLevels()["live_udhar_tea"])
            reopened.close()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun liveOrdersCanRecordAValidatedPartialItemHandoverFromTheScreen() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val setup = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(setup.saveProduct(TapriProduct("partial_ui_tea", "Partial UI Tea", "Chai", 1000, priceConfirmed = true)).contains("Product saved"))
        assertTrue(setup.confirmOpeningStock("partial_ui_tea", 5, "Synthetic partial handover opening count", "partial-ui-stock").contains("5 units"))
        assertTrue(setup.apply("partial-ui-create", ProposedCommand("create", null, "Create synthetic order", "partial_ui_tea", 3)).contains("Order #"))
        val order = setup.allOrders().single()
        assertTrue(setup.apply("partial-ui-ready", ProposedCommand("ready", order.number, "Mark ready", expectedRevision = order.revision)).contains("ready"))
        setup.close()

        val activity = instrumentation.startActivitySync(Intent(context, LiveOrdersActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun awaitNode(prefix: String? = null, hint: String? = null): AccessibilityNodeInfo {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (node == null) return null
                        if ((prefix == null || node.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) &&
                            (hint == null || node.hintText?.toString()?.startsWith(hint, ignoreCase = true) == true)) return node
                        for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
                        return null
                    }
                    find(root)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("UI control not found: prefix=$prefix hint=$hint")
            }
            assertTrue(awaitNode(prefix = "Hand over selected items").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(awaitNode(prefix = "Partial UI Tea ·").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val quantity = awaitNode(hint = "Quantity to hand over")
            assertTrue(quantity.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "1")
            }))
            assertTrue(awaitNode(prefix = "Record handover").performAction(AccessibilityNodeInfo.ACTION_CLICK))

            var updated: CounterOrder? = null
            for (attempt in 0 until 100) {
                CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                    val current = model.allOrders().single()
                    if (current.fulfillment == Fulfillment.PARTIALLY_GIVEN) updated = current
                }
                if (updated != null) break
                Thread.sleep(100)
            }
            val handed = requireNotNull(updated)
            assertEquals(1, handed.lines.single().deliveredQuantity)
            assertEquals(1000, handed.salePaise)
            assertTrue("Partial handover must not post a completed sale", !handed.salePosted)
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                assertEquals(4, model.stockLevels()["partial_ui_tea"])
                assertEquals(1, model.stockMovements().count { it.orderNumber == handed.number && it.reason == "partial_handover" })
                assertEquals(Fulfillment.PARTIALLY_GIVEN, model.allOrders().single().fulfillment)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun liveOrdersPartialHandoverCanSelectMultipleLinesAtomically() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { setup ->
            assertTrue(setup.saveProduct(TapriProduct("multi_handover_tea", "Multi Handover Tea", "Chai", 1200, priceConfirmed = true)).startsWith("Product saved"))
            assertTrue(setup.saveProduct(TapriProduct("multi_handover_snack", "Multi Handover Snack", "Snacks", 2000, priceConfirmed = true)).startsWith("Product saved"))
            assertTrue(setup.confirmOpeningStock("multi_handover_tea", 5, "synthetic multi-line handover tea", "multi-handover-tea-stock").contains("5 units"))
            assertTrue(setup.confirmOpeningStock("multi_handover_snack", 5, "synthetic multi-line handover snack", "multi-handover-snack-stock").contains("5 units"))
            assertTrue(setup.apply("multi-handover-create", ProposedCommand("create", null, "Create order", "multi_handover_tea", 2)).startsWith("Order #"))
            val created = setup.allOrders().single()
            assertTrue(setup.apply("multi-handover-add", ProposedCommand("add", created.number, "Add snack", "multi_handover_snack", 2, expectedRevision = created.revision)).startsWith("Added"))
            val beforeReady = setup.allOrders().single()
            assertTrue(setup.apply("multi-handover-ready", ProposedCommand("ready", beforeReady.number, "Mark ready", expectedRevision = beforeReady.revision)).contains("ready"))
        }
        val activity = instrumentation.startActivitySync(Intent(context, LiveOrdersActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as LiveOrdersActivity
        try {
            fun awaitNode(prefix: String? = null, hint: String? = null): AccessibilityNodeInfo {
                repeat(100) {
                    val root = instrumentation.uiAutomation.rootInActiveWindow
                    fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                        if (node == null) return null
                        if ((prefix == null || node.text?.toString()?.startsWith(prefix, true) == true) &&
                            (hint == null || node.hintText?.toString()?.equals(hint, true) == true)) return node
                        for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
                        return null
                    }
                    find(root)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("UI node not found: prefix=$prefix hint=$hint")
            }
            fun enter(hint: String, value: String) {
                assertTrue(awaitNode(hint = hint).performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
                }))
            }
            assertTrue(awaitNode(prefix = "Hand over selected items").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(awaitNode(prefix = "Multi Handover Tea ·").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(awaitNode(prefix = "Multi Handover Snack ·").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            enter("Quantity for Multi Handover Tea", "1")
            enter("Quantity for Multi Handover Snack", "2")
            assertTrue(awaitNode(prefix = "Record handover").performAction(AccessibilityNodeInfo.ACTION_CLICK))

            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { verify ->
                val order = verify.allOrders().single()
                assertEquals(Fulfillment.PARTIALLY_GIVEN, order.fulfillment)
                assertFalse(order.salePosted)
                assertEquals(1, order.lines.single { it.productId == "multi_handover_tea" }.deliveredQuantity)
                assertEquals(2, order.lines.single { it.productId == "multi_handover_snack" }.deliveredQuantity)
                assertEquals(4, verify.stockLevels()["multi_handover_tea"])
                assertEquals(3, verify.stockLevels()["multi_handover_snack"])
                val movements = verify.stockMovements().filter { it.orderNumber == order.number }
                assertEquals(2, movements.size)
                assertTrue(movements.all { it.reason == "partial_handover" })
                assertEquals(1, verify.auditEvents().count { it.contains("order.partial_handover #${order.number}") })
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun liveOrdersSearchAndStatusFilterOnlyChangeVisibleCards() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val setup = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(setup.saveProduct(TapriProduct("queue_filter_tea", "Queue Filter Tea", "Chai", 1000, priceConfirmed = true)).contains("Product saved"))
        assertTrue(setup.saveProduct(TapriProduct("queue_filter_samosa", "Queue Filter Samosa", "Snacks", 2000, priceConfirmed = true)).contains("Product saved"))
        assertTrue(setup.confirmOpeningStock("queue_filter_tea", 5, "Synthetic queue filter count", "queue-filter-tea-stock").contains("5 units"))
        assertTrue(setup.confirmOpeningStock("queue_filter_samosa", 5, "Synthetic queue filter count", "queue-filter-samosa-stock").contains("5 units"))
        assertTrue(setup.apply("queue-filter-create-ready", ProposedCommand("create", null, "Create ready order", "queue_filter_tea", 1)).contains("Order #"))
        val readyOrder = setup.allOrders().last()
        assertTrue(setup.apply("queue-filter-set-ready", ProposedCommand("ready", readyOrder.number, "Mark ready", expectedRevision = readyOrder.revision)).contains("ready"))
        assertTrue(setup.apply("queue-filter-create-open", ProposedCommand("create", null, "Create open order", "queue_filter_samosa", 1)).contains("Order #"))
        val openOrder = setup.allOrders().first()
        assertTrue(openOrder.number != readyOrder.number)
        setup.close()

        val activity = instrumentation.startActivitySync(Intent(context, LiveOrdersActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            fun findNode(prefix: String? = null, description: String? = null): AccessibilityNodeInfo? {
                val root = instrumentation.uiAutomation.rootInActiveWindow
                fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if (node == null) return null
                    if ((prefix == null || node.text?.toString()?.startsWith(prefix, ignoreCase = true) == true) &&
                        (description == null || node.contentDescription?.toString() == description)) return node
                    for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
                    return null
                }
                return find(root)
            }
            fun await(prefix: String? = null, description: String? = null): AccessibilityNodeInfo {
                repeat(80) {
                    findNode(prefix, description)?.let { return it }
                    Thread.sleep(100)
                }
                throw AssertionError("Live Orders UI item not found: prefix=$prefix description=$description")
            }
            assertTrue(await(description = "Filter live orders").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(await(prefix = "Ready to hand over").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertNotNull("Ready order should remain visible", await(prefix = "Order #${readyOrder.number}"))
            assertNull("Taken order should be hidden by ready filter", findNode(prefix = "Order #${openOrder.number}"))

            assertTrue(await(description = "Filter live orders").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertTrue(await(prefix = "All orders").performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val search = await(description = "Search live orders")
            assertTrue(search.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Samosa")
            }))
            assertNotNull("Matching item should remain visible", await(prefix = "Order #${openOrder.number}"))
            assertNull("Non-matching item should be hidden by search", findNode(prefix = "Order #${readyOrder.number}"))
            CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true).use { model ->
                assertEquals("Filtering must not change either order", 2, model.allOrders().size)
                assertEquals(5, model.stockLevels()["queue_filter_tea"])
                assertEquals(5, model.stockLevels()["queue_filter_samosa"])
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun quickSaleSearchAndCategoryFiltersUseConfiguredProductAliases() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val token = java.util.UUID.randomUUID().toString().replace("-", "").take(8)
        val productId = "quick_filter_$token"
        val alias = "tapri_alias_$token"
        val productName = "Filter Test $token"
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct(productId, productName, "Test Category $token", 1250, favorite = true, priceConfirmed = true, aliases = listOf(alias))).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock(productId, 3, "synthetic UI filter count").startsWith("Opening stock confirmed"))
        model.close()

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(context, QuickSaleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as QuickSaleActivity
        try {
            instrumentation.waitForIdleSync()
            fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
            val all = descendants(activity.window.decorView)
            val search = all.filterIsInstance<EditText>().firstOrNull { it.hint?.toString() == "Search product, category or alias" }
            val spinner = all.filterIsInstance<Spinner>().firstOrNull { it.contentDescription?.toString() == "Filter products by category or favourites" }
            assertNotNull("Quick Sale must expose product search", search)
            assertNotNull("Quick Sale must expose category/favourite filtering", spinner)
            val searchField = search!!
            val filters = spinner!!
            instrumentation.runOnMainSync { searchField.setText(alias.uppercase(java.util.Locale.ROOT)) }
            instrumentation.waitForIdleSync()
            var visible = descendants(activity.window.decorView).filterIsInstance<Button>().any { it.text.toString().contains(productName) }
            assertTrue("Search must match the configured alias case-insensitively", visible)
            val categoryIndex = (0 until filters.count).first { filters.getItemAtPosition(it).toString() == "Test Category $token" }
            instrumentation.runOnMainSync { filters.setSelection(categoryIndex) }
            instrumentation.waitForIdleSync()
            visible = descendants(activity.window.decorView).filterIsInstance<Button>().any { it.text.toString().contains(productName) }
            assertTrue("Category filter must keep matching products visible", visible)
            val favouriteIndex = (0 until filters.count).first { filters.getItemAtPosition(it).toString() == "Favourites" }
            instrumentation.runOnMainSync { filters.setSelection(favouriteIndex) }
            instrumentation.waitForIdleSync()
            visible = descendants(activity.window.decorView).filterIsInstance<Button>().any { it.text.toString().contains(productName) }
            assertTrue("Favourite filter must keep the configured favourite product visible", visible)
            instrumentation.runOnMainSync { searchField.setText("no_match_$token") }
            instrumentation.waitForIdleSync()
            assertTrue(descendants(activity.window.decorView).filterIsInstance<TextView>().any { it.text.toString() == "No products match this search and filter." })

            instrumentation.runOnMainSync {
                searchField.text.clear()
                filters.setSelection((0 until filters.count).first { filters.getItemAtPosition(it).toString() == "All products" })
            }
            instrumentation.waitForIdleSync()
            val productButton = descendants(activity.window.decorView).filterIsInstance<Button>()
                .first { it.text.toString().startsWith("$productName ·") }
            instrumentation.runOnMainSync { productButton.performClick() }
            instrumentation.waitForIdleSync()
            fun quantityButton(action: String) = descendants(activity.window.decorView).filterIsInstance<Button>()
                .first { it.contentDescription?.toString() == "$action quantity for $productName" }
            instrumentation.runOnMainSync { quantityButton("Increase").performClick() }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { quantityButton("Increase").performClick() }
            instrumentation.waitForIdleSync()
            assertTrue(descendants(activity.window.decorView).filterIsInstance<TextView>().any { it.text.toString().contains("3 units × $productName") })
            instrumentation.runOnMainSync { quantityButton("Increase").performClick() }
            instrumentation.waitForIdleSync()
            assertTrue(descendants(activity.window.decorView).filterIsInstance<TextView>().any {
                it.text.toString() == "Not enough recorded stock for $productName. Receive/count stock first."
            })
            instrumentation.runOnMainSync { quantityButton("Decrease").performClick() }
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { quantityButton("Increase").performClick() }
            instrumentation.waitForIdleSync()
            assertTrue(descendants(activity.window.decorView).filterIsInstance<TextView>().any { it.text.toString().contains("3 units × $productName") })
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
        }
        val verify = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(3, verify.stockLevels()[productId])
        assertTrue("Changing cart quantities must not post a sale before checkout", verify.allOrders().isEmpty())
        verify.close()
    }

    @Test fun scannerCodeInputSelectsExactProductWithoutPostingSale() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        runCatching { InstrumentationRegistry.getInstrumentation().uiAutomation.revokeRuntimePermission(context.packageName, Manifest.permission.CAMERA) }
        val token = java.util.UUID.randomUUID().toString().replace("-", "").take(8)
        val id = "scan_ui_$token"
        val name = "Scanner Tea $token"
        val code = "EAN-$token"
        val setup = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(setup.saveProduct(TapriProduct(id, name, "Scanner Test", 1250, priceConfirmed = true, scanCode = code)).startsWith("Product saved"))
        assertTrue(setup.confirmOpeningStock(id, 2, "scanner UI fixture").startsWith("Opening stock confirmed"))
        setup.close()

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(context, QuickSaleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as QuickSaleActivity
        try {
            instrumentation.waitForIdleSync()
            fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
            assertTrue("Camera scan is an explicit Quick Sale option", descendants(activity.window.decorView).filterIsInstance<Button>().any { it.text.toString() == "Scan product with camera" })
            assertEquals(android.content.pm.PackageManager.PERMISSION_DENIED, context.packageManager.checkPermission(Manifest.permission.CAMERA, context.packageName))
            val scanInput = descendants(activity.window.decorView).filterIsInstance<EditText>()
                .firstOrNull { it.hint?.toString() == "Scan barcode / QR with paired keyboard scanner" }
            assertNotNull("Quick Sale must expose the scanner keyboard-wedge field", scanInput)
            instrumentation.runOnMainSync {
                scanInput!!.setText("  $code  ")
                scanInput.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE)
            }
            instrumentation.waitForIdleSync()
            var views = descendants(activity.window.decorView)
            assertTrue(views.filterIsInstance<TextView>().any { it.text.toString().contains("1 units × $name") })
            assertTrue(views.filterIsInstance<TextView>().any { it.text.toString().contains("Scanned $name") })

            instrumentation.runOnMainSync {
                scanInput!!.setText("unknown-$token")
                scanInput.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE)
            }
            instrumentation.waitForIdleSync()
            views = descendants(activity.window.decorView)
            assertTrue(views.filterIsInstance<TextView>().any { it.text.toString().contains("No unique active product matches this code") })
            assertTrue(views.filterIsInstance<TextView>().any { it.text.toString().contains("1 units × $name") })
            val check = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            assertTrue("Scanning selects cart items only; checkout alone commits a sale", check.allOrders().isEmpty())
            assertEquals(2, check.stockLevels()[id])
            check.close()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun cameraScannerResultReturnsOnlyProductCodeForExistingQuickSaleValidation() {
        val rawCode = "EAN-CAMERA-123"
        val result = CameraBarcodeScannerActivity.resultIntent(code = rawCode)
        assertEquals(rawCode, result.getStringExtra(CameraBarcodeScannerActivity.EXTRA_PRODUCT_CODE))
        assertNull(result.getStringExtra(CameraBarcodeScannerActivity.EXTRA_RESULT_MESSAGE))
        assertEquals(setOf(CameraBarcodeScannerActivity.EXTRA_PRODUCT_CODE), result.extras?.keySet())
    }

    @Test fun mlKitCameraDecoderReadsSyntheticProductQrImage() {
        val expectedCode = "TAPRI-QR-${java.util.UUID.randomUUID().toString().take(8)}"
        val matrix = QRCodeWriter().encode(expectedCode, BarcodeFormat.QR_CODE, 480, 480)
        val pixels = IntArray(matrix.width * matrix.height) { index ->
            val x = index % matrix.width
            val y = index / matrix.width
            if (matrix[x, y]) Color.BLACK else Color.WHITE
        }
        val bitmap = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, matrix.width, 0, 0, matrix.width, matrix.height)
        val scanner = CameraBarcodeScannerActivity.newProductBarcodeScanner()
        try {
            val decoded = Tasks.await(scanner.process(InputImage.fromBitmap(bitmap, 0)), 20, TimeUnit.SECONDS)
            assertTrue("The production decoder should detect a QR code", decoded.isNotEmpty())
            assertEquals(expectedCode, decoded.single().rawValue)
            assertEquals(com.google.mlkit.vision.barcode.common.Barcode.FORMAT_QR_CODE, decoded.single().format)
        } finally {
            scanner.close()
            bitmap.recycle()
        }
    }

    @Test fun cameraScannerResultUsesQuickSaleCatalogueValidationWithoutPostingSale() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val token = java.util.UUID.randomUUID().toString().replace("-", "").take(8)
        val productId = "camera_scan_$token"
        val productName = "Camera Scan Tea $token"
        val code = "QR-TEA-$token"
        val setup = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(setup.saveProduct(TapriProduct(productId, productName, "Scanner Test", 1_250, priceConfirmed = true, scanCode = code)).startsWith("Product saved"))
        assertTrue(setup.confirmOpeningStock(productId, 2, "camera scan result fixture").startsWith("Opening stock confirmed"))
        setup.close()

        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val activity = instrumentation.startActivitySync(Intent(context, QuickSaleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as QuickSaleActivity
        try {
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync {
                activity.handleCameraScanResult(
                    android.app.Activity.RESULT_OK,
                    CameraBarcodeScannerActivity.resultIntent(code = code)
                )
            }
            instrumentation.waitForIdleSync()
            fun descendants(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()
            var views = descendants(activity.window.decorView)
            assertTrue("The camera result must resolve through the configured catalogue", views.filterIsInstance<TextView>().any { it.text.toString().contains("1 units × $productName") })
            assertTrue(views.filterIsInstance<TextView>().any { it.text.toString().contains("Scanned $productName") })

            instrumentation.runOnMainSync {
                activity.handleCameraScanResult(
                    android.app.Activity.RESULT_OK,
                    CameraBarcodeScannerActivity.resultIntent(code = "UNKNOWN-$token")
                )
            }
            instrumentation.waitForIdleSync()
            views = descendants(activity.window.decorView)
            assertTrue(views.filterIsInstance<TextView>().any { it.text.toString().contains("No unique active product matches this code") })
            assertTrue("An unknown scan must not discard the existing draft", views.filterIsInstance<TextView>().any { it.text.toString().contains("1 units × $productName") })

            instrumentation.runOnMainSync {
                activity.handleCameraScanResult(
                    android.app.Activity.RESULT_CANCELED,
                    CameraBarcodeScannerActivity.resultIntent(message = "Camera permission was denied. Type a product code or use a paired scanner; no order changed.")
                )
            }
            instrumentation.waitForIdleSync()
            views = descendants(activity.window.decorView)
            assertTrue("A denied/cancelled camera result explains the typed fallback", views.filterIsInstance<TextView>().any { it.text.toString().contains("Camera permission was denied") })
            assertTrue("A denied/cancelled camera result must preserve the draft", views.filterIsInstance<TextView>().any { it.text.toString().contains("1 units × $productName") })
            val verification = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
            assertTrue("Scanning stages a draft; normal checkout is still required", verification.allOrders().isEmpty())
            assertEquals(2, verification.stockLevels()[productId])
            verification.close()
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.waitForIdleSync()
            context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        }
    }

    @Test fun schemaV26ToV27AddsScannerCodeWithoutChangingOrdersOrStock() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        var model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("scan_migration_tea", "Scanner Migration Tea", "Test", 1500, priceConfirmed = true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("scan_migration_tea", 4, "v26 migration fixture").startsWith("Opening stock confirmed"))
        assertTrue(model.quickSale(listOf("scan_migration_tea" to 1), "cash", commandId = "scan-v26-sale").startsWith("Quick sale"))
        model.close()

        val old = SqliteCounterPersistence(context)
        old.writableDatabase.execSQL("DROP INDEX product_catalog_scan_code_unique")
        old.writableDatabase.execSQL("ALTER TABLE product_catalog DROP COLUMN scan_code")
        old.writableDatabase.version = 26
        old.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(34, SqliteCounterPersistence.DATABASE_VERSION)
        assertEquals(34, SqliteCounterPersistence(context).use { it.readableDatabase.version })
        assertNull(model.products().single { it.productId == "scan_migration_tea" }.scanCode)
        assertEquals(1, model.allOrders().size)
        assertEquals(1500, model.allOrders().single().salePaise)
        assertEquals(3, model.stockLevels()["scan_migration_tea"])
        assertTrue(model.saveProduct(model.products().single { it.productId == "scan_migration_tea" }.copy(scanCode = "MIG-TEA-01")).startsWith("Product saved"))
        model.close()

        val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals("MIG-TEA-01", reopened.products().single { it.productId == "scan_migration_tea" }.scanCode)
        assertEquals(1, reopened.allOrders().size)
        assertEquals(3, reopened.stockLevels()["scan_migration_tea"])
        reopened.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    @Test fun syncEnvelopeMapperCreatesBackendCompatibleRequestWithRevision() {
        val identity = SyncEnvelopeIdentity(
            "11111111-1111-4111-8111-111111111111",
            "22222222-2222-4222-8222-222222222222",
            "33333333-3333-4333-8333-333333333333"
        )
        val event = SyncOutboxEvent("44444444-4444-4444-8444-444444444444", "sale-command-1", 1,
            "{\"kind\":\"projection_delta.v1\",\"orders\":[],\"stock\":[{\"productId\":\"tea\",\"quantity\":2}],\"stockMovements\":[],\"customerCredits\":[],\"repayments\":[],\"paymentEntries\":[]}")
        val secondEvent = event.copy(eventId = "55555555-5555-4555-8555-555555555555", commandId = "sale-command-2")
        val mapped = org.json.JSONObject(SyncEnvelopeMapper.batch(identity, 7L, listOf(event, secondEvent))!!)
        assertEquals(identity.shopId, mapped.getString("shopId"))
        val envelope = mapped.getJSONArray("events").getJSONObject(0)
        assertEquals("business.command.v1", envelope.getString("type"))
        assertEquals(1, envelope.getInt("schemaVersion"))
        assertEquals(identity.businessId, envelope.getString("businessId"))
        assertEquals(identity.shopId, envelope.getString("shopId"))
        assertEquals(identity.deviceId, envelope.getString("deviceId"))
        assertEquals(7L, envelope.getLong("baseRevision"))
        assertEquals(event.commandId, envelope.getString("commandId"))
        assertEquals("projection_delta.v1", envelope.getJSONObject("payload").getString("kind"))
        assertEquals(8L, mapped.getJSONArray("events").getJSONObject(1).getLong("baseRevision"))
        assertNull(SyncEnvelopeMapper.batch(identity, Long.MAX_VALUE, listOf(event, secondEvent)))
        assertNull(SyncEnvelopeMapper.batch(identity, 7L, listOf(event, event)))
    }

    @Test fun configuredSalesRequireAuditedPhysicalOpeningCountAndPersistIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        var failOnce = true
        val persistence = SqliteCounterPersistence(context, CounterPersistenceFaultInjector {
            if (failOnce) { failOnce = false; throw IllegalStateException("synthetic stock count commit failure") }
        })
        val model = CounterModel(persistence, requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("cutting_chai", "Cutting Chai", "Chai", 1200, true, true, true)).startsWith("Product saved"))
        assertEquals(false, model.isStockConfirmed("cutting_chai"))
        assertTrue(model.quickSale(listOf("cutting_chai" to 1), "cash", commandId = "before-count").contains("Opening stock has not been physically confirmed"))
        assertTrue(model.allOrders().isEmpty())
        assertTrue(model.confirmOpeningStock("cutting_chai", 3, "physical count", "opening-count-1").startsWith("Could not save this action locally"))
        assertEquals(false, model.isStockConfirmed("cutting_chai"))
        assertEquals(0, model.stockLevels()["cutting_chai"])
        assertTrue(model.confirmOpeningStock("cutting_chai", 3, "physical count", "opening-count-1").contains("3 units"))
        assertEquals(true, model.isStockConfirmed("cutting_chai"))
        assertEquals(3, model.stockLevels()["cutting_chai"])
        assertTrue(model.stockMovements().single().let { it.quantityDelta == 3 && it.reason.startsWith("opening_count:") })
        assertTrue(model.quickSale(listOf("cutting_chai" to 2), "cash", commandId = "after-count").startsWith("Quick sale"))
        model.close()

        val reopened = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(true, reopened.isStockConfirmed("cutting_chai"))
        assertEquals(1, reopened.stockLevels()["cutting_chai"])
        assertEquals(1, reopened.localBusinessSummary().stockConfirmedProductCount)
        assertEquals(1, reopened.stockMovements().count { it.reason.startsWith("opening_count:") })
        assertEquals("Duplicate command ignored.", reopened.confirmOpeningStock("cutting_chai", 3, "physical count", "opening-count-1"))
        assertEquals(1, reopened.stockLevels()["cutting_chai"])
        reopened.close()
        context.deleteDatabase("chai_tapri_counter.db")
    }


    @Test fun shopSetupIsSavedInEncryptedMetadataAndRespectsRecoveryWriteBarrier() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context))
        val profile = ShopProfile("Shree Tea Corner", "tea_snacks", "mr-IN", "INR")
        assertTrue(model.saveShopProfile(profile).startsWith("Shop setup saved"))
        val blocked = BusinessWriteBarrier.duringMaintenance("test recovery") {
            model.saveShopProfile(profile.copy(shopName = "Must Not Save"))
        }
        assertTrue(blocked.contains("could not be saved"))
        model.close()

        val reopenedPersistence = SqliteCounterPersistence(context)
        val reopened = CounterModel(reopenedPersistence)
        assertEquals(profile, reopened.shopProfile())
        assertTrue(reopened.allOrders().isEmpty())
        assertEquals(0, reopened.creditBalance("any-customer"))
        assertEquals(1L, reopenedPersistence.readableDatabase.rawQuery("SELECT COUNT(*) FROM audit_events WHERE event LIKE 'shop.profile_updated%'", null).use { it.moveToFirst(); it.getLong(0) })
        assertEquals(0L, reopenedPersistence.readableDatabase.rawQuery("SELECT COUNT(*) FROM sync_outbox WHERE command_id LIKE 'shop-profile-%' AND status='pending'", null).use { it.moveToFirst(); it.getLong(0) })
        assertEquals(1L, reopenedPersistence.readableDatabase.rawQuery("SELECT COUNT(*) FROM sync_outbox WHERE command_id LIKE 'shop-profile-%' AND status='blocked_contract' AND blocked_reason='shop_settings_contract_pending'", null).use { it.moveToFirst(); it.getLong(0) })
        reopened.close()
        context.deleteDatabase("chai_tapri_counter.db")
    }
    @Test fun partialItemRefundCreditReversalAndLedgerSurviveRestart() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")

        val first = CounterModel(SqliteCounterPersistence(context), setOf("samosa"))
        assertTrue(first.confirmOpeningStock("cutting_chai", 100, "synthetic initial count", "partial-stock-chai").contains("100 units"))
        assertTrue(first.confirmOpeningStock("samosa", 100, "synthetic initial count", "partial-stock-samosa").contains("100 units"))
        first.apply("partial-create", ProposedCommand("create", null, "one cutting chai", "cutting_chai", 1))
        val order = first.allOrders().single().number
        first.apply("partial-add", ProposedCommand("add", order, "one samosa", "samosa", 1, expectedRevision = first.allOrders().single().revision))
        first.apply("partial-ready", ProposedCommand("ready", order, "ready", expectedRevision = first.allOrders().single().revision))
        first.apply("partial-given", ProposedCommand("given", order, "given", expectedRevision = first.allOrders().single().revision))
        first.recordCash(order, 1000, "partial-cash", first.allOrders().single().revision)
        first.recordUdhar(order, "return-customer", "partial-credit", 2000, first.allOrders().single().revision)
        first.repayCredit("return-customer", 500, "partial-repayment")
        assertTrue(first.refundItems(order, mapOf("samosa" to 1), "returned sealed item", mapOf("samosa" to "restock"), true, "partial-refund", first.allOrders().single().revision).contains("Refund"))
        assertEquals(1000, first.allOrders().single().paidPaise)
        assertEquals(0, first.creditBalance("return-customer"))
        first.close()

        val reopened = CounterModel(SqliteCounterPersistence(context), setOf("samosa"))
        val restored = reopened.allOrders().single()
        assertEquals(2000, restored.refundedPaise)
        assertEquals(500, restored.cashRefundedPaise)
        assertEquals(1500, restored.creditReversedPaise)
        assertEquals(1, restored.lines.single { it.productId == "samosa" }.refundedQuantity)
        assertEquals(0, reopened.creditBalance("return-customer"))
        assertEquals(1500, reopened.customerCredits().single().reversedPaise)
        assertEquals(-500, reopened.paymentHistory().single { it.kind == "cash_refund" }.amountPaise)
        assertEquals(-1500, reopened.paymentHistory().single { it.kind == "credit_reversal" }.amountPaise)
        assertEquals(100, reopened.stockLevels()["samosa"])
        assertEquals("Duplicate command ignored.", reopened.refundItems(restored.number, mapOf("samosa" to 1), "returned sealed item", mapOf("samosa" to "restock"), true, "partial-refund", restored.revision))
        assertEquals(100, reopened.stockLevels()["samosa"])
        reopened.close()
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun failedSQLiteCommitRollsBackProjectionReceiptAndOutbox() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        var failOnce = true
        val persistence = SqliteCounterPersistence(context, CounterPersistenceFaultInjector {
            if (failOnce) { failOnce = false; throw IllegalStateException("synthetic mid-transaction failure") }
        })
        val model = CounterModel(persistence)
        assertTrue(model.apply("atomic-create", ProposedCommand("create", null, "create", "chai", 1)).startsWith("Could not save"))
        assertTrue(model.allOrders().isEmpty())
        assertEquals(0, model.stockLevels()["chai"])
        val reopenedAfterRollback = CounterModel(SqliteCounterPersistence(context))
        assertTrue(reopenedAfterRollback.allOrders().isEmpty())
        assertTrue(reopenedAfterRollback.apply("atomic-create", ProposedCommand("create", null, "create", "chai", 1)).contains("Order #12"))
        val reopenedAfterCommit = CounterModel(SqliteCounterPersistence(context))
        assertEquals("Duplicate command ignored.", reopenedAfterCommit.apply("atomic-create", ProposedCommand("create", null, "create", "chai", 1)))
        assertEquals(0, reopenedAfterCommit.stockLevels()["chai"])
        reopenedAfterRollback.close(); reopenedAfterCommit.close()
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun newDatabaseIsCiphertextAndMissingDeviceKeyFailsClosed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context))
        model.apply("cipher-test-create", ProposedCommand("create", null, "one chai", "chai", 1))
        model.close()
        val databaseFile = context.getDatabasePath("chai_tapri_counter.db")
        assertTrue(databaseFile.exists())
        assertTrue(!SecureDatabaseKeyManager.isLegacyPlaintextDatabase(databaseFile))
        try {
            android.database.sqlite.SQLiteDatabase.openDatabase(databaseFile.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { plainDb ->
                plainDb.rawQuery("SELECT name FROM sqlite_master", null).use { it.moveToFirst() }
            }
            throw AssertionError("Platform SQLite unexpectedly opened SQLCipher data as plaintext")
        } catch (_: android.database.sqlite.SQLiteException) { }

        val isolatedFile = java.io.File(context.cacheDir, "key-loss-test-${java.util.UUID.randomUUID()}.db")
        val namespace = "key-loss-instrumentation-${java.util.UUID.randomUUID()}"
        val manager = SecureDatabaseKeyManager(context, isolatedFile, namespace)
        manager.getOrCreatePassphrase().fill(0)
        isolatedFile.writeBytes(ByteArray(64) { (it + 1).toByte() })
        SecureDatabaseKeyManager.removeWrappingKeyForTests(namespace)
        try {
            SecureDatabaseKeyManager(context, isolatedFile, namespace).getOrCreatePassphrase()
            throw AssertionError("Missing Keystore key must fail closed")
        } catch (_: DatabaseKeyUnavailableException) { }
        isolatedFile.delete()
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun authenticatedBackupCanRecoverSameShopAfterDeviceKeyLossWithoutDiscardingCiphertext() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = "key-lost-recovery.db"
        val namespace = "key-lost-recovery-instrumentation-${java.util.UUID.randomUUID()}"
        context.deleteDatabase(databaseName)
        val original = CounterModel(SqliteCounterPersistence(context, databaseName, namespace))
        assertTrue(original.confirmOpeningStock("chai", 10, "synthetic key-loss fixture", "key-loss-stock").contains("10 units"))
        original.apply("key-loss-order", ProposedCommand("create", null, "one chai", "chai", 1))
        val orderNo = original.allOrders().single().number
        assertTrue(original.apply("key-loss-ready", ProposedCommand("ready", orderNo, "ready", expectedRevision = original.allOrders().single().revision)).contains("ready"))
        assertTrue(original.apply("key-loss-given", ProposedCommand("given", orderNo, "given", expectedRevision = original.allOrders().single().revision)).contains("given"))
        assertTrue(original.recordCash(orderNo, 1500, "key-loss-cash", original.allOrders().single().revision).contains("Cash declared"))
        original.close()

        val secret = "key-loss-recovery-2026".toCharArray()
        val output = java.io.ByteArrayOutputStream()
        PortableSnapshotBackup(context, databaseName, namespace).export(output, secret.copyOf())
        val identity = SqliteCounterPersistence(context, databaseName, namespace).use { it.shopIdentity() }
        val databaseFile = context.getDatabasePath(databaseName)
        val lostCiphertext = databaseFile.readBytes()
        SecureDatabaseKeyManager.removeWrappingKeyForTests(namespace)

        // A mismatched local binding must reject before replacing or archiving the locked database.
        context.getSharedPreferences("chai_tapri_shop_identity_guard", android.content.Context.MODE_PRIVATE)
            .edit().putString("$namespace:$databaseName", java.util.UUID.randomUUID().toString()).commit()
        try {
            PortableSnapshotBackup(context, databaseName, namespace).restore(output.toByteArray().inputStream(), secret.copyOf(), true)
            throw AssertionError("A backup with a different local recovery binding must be rejected")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message.orEmpty().contains("local recovery binding"))
        }
        assertTrue(databaseFile.readBytes().contentEquals(lostCiphertext))
        assertTrue(context.databaseList().none { it.startsWith("$databaseName.key-lost-") })

        context.getSharedPreferences("chai_tapri_shop_identity_guard", android.content.Context.MODE_PRIVATE)
            .edit().putString("$namespace:$databaseName", identity).commit()
        val preview = PortableSnapshotBackup(context, databaseName, namespace).verify(output.toByteArray().inputStream(), secret.copyOf())
        assertEquals("A trusted same-shop binding should permit recovery preflight after local-key loss", identity.takeLast(8), preview.shopIdentitySuffix)
        val oldEnvelope = SecureDatabaseKeyManager(context, databaseFile, namespace).envelopeSnapshot()
        try {
            PortableSnapshotBackup(context, databaseName, namespace, BackupFaultInjector { point ->
                if (point == BackupFaultPoint.AFTER_DATABASE_REPLACED) throw java.io.IOException("synthetic failure after key switch")
            }).restore(output.toByteArray().inputStream(), secret.copyOf(), true)
            throw AssertionError("Post-switch failure must roll back the database and key envelope")
        } catch (_: IllegalStateException) { }
        assertTrue("Rollback must restore the original ciphertext byte-for-byte", databaseFile.readBytes().contentEquals(lostCiphertext))
        assertEquals(oldEnvelope?.alias, SecureDatabaseKeyManager(context, databaseFile, namespace).envelopeSnapshot()?.alias)

        PortableSnapshotBackup(context, databaseName, namespace).restore(output.toByteArray().inputStream(), secret.copyOf(), true)
        val restored = CounterModel(SqliteCounterPersistence(context, databaseName, namespace))
        assertEquals(1, restored.allOrders().size)
        assertEquals(1500, restored.allOrders().single().paidPaise)
        assertEquals("Duplicate command ignored.", restored.apply("key-loss-given", ProposedCommand("given", orderNo, "given")))
        restored.close()
        val archives = context.databaseList().filter { it.startsWith("$databaseName.key-lost-") }
        assertEquals("The prior unreadable encrypted database must remain archived", 1, archives.size)
        assertTrue(context.getDatabasePath(archives.single()).exists())
        secret.fill('\u0000')
        context.deleteDatabase(databaseName)
        archives.forEach(context::deleteDatabase)
        context.getSharedPreferences("chai_tapri_shop_identity_guard", android.content.Context.MODE_PRIVATE)
            .edit().remove("$namespace:$databaseName").commit()
    }

    @Test fun corruptLegacyDatabaseIsPreservedAndNeverReplacedWithAnEmptyStore() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val file = context.getDatabasePath("chai_tapri_counter.db")
        val corruptBytes = "SQLite format 3\u0000synthetic-corruption".toByteArray(Charsets.US_ASCII)
        file.writeBytes(corruptBytes)
        try {
            SqliteCounterPersistence(context)
            throw AssertionError("Corrupt legacy database must fail migration")
        } catch (_: Exception) { }
        assertTrue(file.exists())
        assertTrue(file.readBytes().contentEquals(corruptBytes))
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun portableEncryptedBackupRestoresFinancialSnapshotAndRejectsBadOrRepeatedImport() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context))
        assertTrue(model.confirmOpeningStock("chai", 100, "synthetic initial count", "backup-opening-stock").contains("100 units"))
        model.apply("backup-create", ProposedCommand("create", null, "one chai", "chai", 1))
        val orderNumber = model.allOrders().single().number
        model.apply("backup-ready", ProposedCommand("ready", orderNumber, "ready", expectedRevision = model.allOrders().single().revision))
        model.apply("backup-given", ProposedCommand("given", orderNumber, "given", expectedRevision = model.allOrders().single().revision))
        model.recordCash(orderNumber, 1500, "backup-cash", model.allOrders().single().revision)
        model.close()

        val recoverySecret = "tapri-backup-secret-2026".toCharArray()
        val output = java.io.ByteArrayOutputStream()
        PortableSnapshotBackup(context).export(output, recoverySecret)
        val backup = output.toByteArray()
        assertTrue(backup.size > 4096)
        assertTrue(!String(backup, Charsets.ISO_8859_1).contains("SQLite format 3"))
        val throwingOutput = object : java.io.OutputStream() {
            override fun write(value: Int) { throw java.io.IOException("synthetic full destination") }
            override fun write(bytes: ByteArray, offset: Int, length: Int) { throw java.io.IOException("synthetic full destination") }
        }
        try {
            PortableSnapshotBackup(context).export(throwingOutput, "tapri-backup-secret-2026".toCharArray())
            throw AssertionError("Failed backup destination must report a failure")
        } catch (_: java.io.IOException) { }
        assertTrue(!context.getDatabasePath("chai_tapri_counter.db.portable-export").exists())

        try {
            PortableSnapshotBackup(context).restore(backup.inputStream(), "tapri-backup-secret-2026".toCharArray(), false)
            throw AssertionError("Restore must require explicit replacement confirmation")
        } catch (_: IllegalArgumentException) { }
        try {
            PortableSnapshotBackup(context).restore(backup.inputStream(), "incorrect-recovery-secret".toCharArray(), true)
            throw AssertionError("Incorrect recovery secret must be rejected")
        } catch (_: Exception) { }
        val corruptedBackup = backup.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 0x5a).toByte() }
        try {
            PortableSnapshotBackup(context).restore(corruptedBackup.inputStream(), "tapri-backup-secret-2026".toCharArray(), true)
            throw AssertionError("Corrupted portable snapshot must be rejected")
        } catch (_: Exception) { }
        val alteredHeader = backup.copyOf().also { it[40] = (it[40].toInt() xor 0x01).toByte() }
        try {
            PortableSnapshotBackup(context).restore(alteredHeader.inputStream(), "tapri-backup-secret-2026".toCharArray(), true)
            throw AssertionError("Altered backup ID must fail header authentication")
        } catch (_: Exception) { }
        val afterBadImport = CounterModel(SqliteCounterPersistence(context))
        assertEquals(1, afterBadImport.allOrders().size)
        assertEquals(1500, afterBadImport.allOrders().single().paidPaise)
        afterBadImport.close()

        val postBackupModel = CounterModel(SqliteCounterPersistence(context))
        postBackupModel.apply("after-backup-create", ProposedCommand("create", null, "one samosa", "samosa", 1))
        postBackupModel.close()
        val noSpaceDuringStaging = object : BackupFaultInjector {
            override fun at(point: BackupFaultPoint) = Unit
            override fun wrapImportStaging(output: java.io.OutputStream): java.io.OutputStream = object : java.io.FilterOutputStream(output) {
                private var accepted = 0
                override fun write(value: Int) {
                    if (accepted >= 1024) throw java.io.IOException("synthetic ENOSPC during portable staging")
                    out.write(value); accepted++
                }
                override fun write(bytes: ByteArray, offset: Int, length: Int) {
                    val allowed = (1024 - accepted).coerceAtLeast(0).coerceAtMost(length)
                    if (allowed > 0) { out.write(bytes, offset, allowed); accepted += allowed }
                    if (allowed < length) throw java.io.IOException("synthetic ENOSPC during portable staging")
                }
            }
        }
        try {
            PortableSnapshotBackup(context, SqliteCounterPersistence.DATABASE_NAME, "default", noSpaceDuringStaging)
                .restore(backup.inputStream(), "tapri-backup-secret-2026".toCharArray(), true)
            throw AssertionError("A short write while staging a restore must fail safely")
        } catch (error: java.io.IOException) {
            assertTrue(error.message.orEmpty().contains("ENOSPC"))
        }
        val afterStagingFailure = CounterModel(SqliteCounterPersistence(context))
        assertEquals(2, afterStagingFailure.allOrders().size)
        assertTrue(afterStagingFailure.allOrders().any { it.items.contains("Samosa") })
        afterStagingFailure.close()
        assertTrue(!context.getDatabasePath("chai_tapri_counter.db.portable-import").exists())
        assertTrue(!context.getDatabasePath("chai_tapri_counter.db.restore-staged").exists())
        assertEquals(null, BusinessWriteBarrier.currentMaintenance())
        try {
            PortableSnapshotBackup(context, SqliteCounterPersistence.DATABASE_NAME, "default", BackupFaultInjector { point ->
                if (point == BackupFaultPoint.AFTER_ACTIVE_PRESERVED) throw java.io.IOException("synthetic process interruption after preserving the active database")
            }).restore(backup.inputStream(), "tapri-backup-secret-2026".toCharArray(), true)
            throw AssertionError("Injected replacement interruption must fail")
        } catch (_: java.io.IOException) { }
        val afterInterruptedReplace = CounterModel(SqliteCounterPersistence(context))
        assertEquals("Failed replacement must roll back to the prior shop snapshot", 2, afterInterruptedReplace.allOrders().size)
        assertTrue(afterInterruptedReplace.allOrders().any { it.items.contains("Samosa") })
        afterInterruptedReplace.close()
        try {
            PortableSnapshotBackup(context, SqliteCounterPersistence.DATABASE_NAME, "default", BackupFaultInjector { point ->
                if (point == BackupFaultPoint.AFTER_DATABASE_REPLACED) throw java.io.IOException("synthetic failure during replacement verification")
            }).restore(backup.inputStream(), "tapri-backup-secret-2026".toCharArray(), true)
            throw AssertionError("Post-replacement fault must roll back")
        } catch (_: IllegalStateException) { }
        val afterVerifiedRollback = CounterModel(SqliteCounterPersistence(context))
        assertEquals(2, afterVerifiedRollback.allOrders().size)
        afterVerifiedRollback.close()

        PortableSnapshotBackup(context).restore(backup.inputStream(), "tapri-backup-secret-2026".toCharArray(), true)
        val restored = CounterModel(SqliteCounterPersistence(context))
        assertEquals(1, restored.allOrders().size)
        assertEquals(1500, restored.allOrders().single().paidPaise)
        assertEquals(1, restored.paymentHistory().count { it.kind == "order_collection" && it.method == "cash" })
        assertEquals("Duplicate command ignored.", restored.apply("backup-given", ProposedCommand("given", orderNumber, "given")))
        restored.close()
        try {
            PortableSnapshotBackup(context).restore(backup.inputStream(), "tapri-backup-secret-2026".toCharArray(), true)
            throw AssertionError("The same portable snapshot must not be imported twice")
        } catch (_: IllegalArgumentException) { }
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun partialBackupExportFailurePreservesShopDataCleansSnapshotAndReleasesWrites() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = SqliteCounterPersistence.DATABASE_NAME
        context.deleteDatabase(databaseName)
        val model = CounterModel(SqliteCounterPersistence(context))
        assertTrue(model.apply("short-export-original", ProposedCommand("create", null, "one chai", "chai", 1)).contains("Order"))
        val originalOrder = model.allOrders().single()
        model.close()

        val partialArchive = java.io.ByteArrayOutputStream()
        val failingDestination = object : java.io.OutputStream() {
            private var accepted = 0
            override fun write(value: Int) {
                if (accepted >= 96) throw java.io.IOException("synthetic destination failure after partial encrypted archive")
                partialArchive.write(value)
                accepted++
            }
            override fun write(bytes: ByteArray, offset: Int, length: Int) {
                val available = (96 - accepted).coerceAtLeast(0).coerceAtMost(length)
                if (available > 0) {
                    partialArchive.write(bytes, offset, available)
                    accepted += available
                }
                if (available < length) throw java.io.IOException("synthetic destination failure after partial encrypted archive")
            }
        }
        try {
            PortableSnapshotBackup(context).export(failingDestination, "synthetic-export-secret-2026".toCharArray())
            throw AssertionError("A partially written export must fail")
        } catch (error: java.io.IOException) {
            assertTrue(error.message.orEmpty().contains("partial encrypted archive"))
        }

        assertTrue("The failure must occur after an archive prefix was written", partialArchive.size() >= 96)
        assertTrue(!context.getDatabasePath("$databaseName.portable-export").exists())
        assertTrue(!java.io.File(context.getDatabasePath("$databaseName.portable-export").path + "-wal").exists())
        assertEquals(null, BusinessWriteBarrier.currentMaintenance())

        val reopened = CounterModel(SqliteCounterPersistence(context))
        assertEquals(listOf(originalOrder.totalPaise), reopened.allOrders().map { it.totalPaise })
        assertTrue(reopened.apply("short-export-followup", ProposedCommand("create", null, "one samosa", "samosa", 1)).contains("Order"))
        assertEquals(2, reopened.allOrders().size)
        reopened.close()
        context.deleteDatabase(databaseName)
    }

    @Test fun recoverySecretsAreClearedWhenMaintenanceAdmissionIsInterrupted() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val operation = BusinessWriteBarrier.tryBeginBusinessOperation()
        assertNotNull("Synthetic active operation should hold backup/restore maintenance admission", operation)
        try {
            fun assertSecretClearedWhenInterrupted(secret: CharArray, action: () -> Unit) {
                val failure = java.util.concurrent.atomic.AtomicReference<Throwable?>()
                val worker = Thread {
                    try { action() } catch (error: Throwable) { failure.set(error) }
                }
                worker.start()
                val waitingDeadline = System.currentTimeMillis() + 5_000
                while (worker.state != Thread.State.WAITING && worker.isAlive && System.currentTimeMillis() < waitingDeadline) Thread.sleep(10)
                assertEquals("Operation should be waiting for the active business lease", Thread.State.WAITING, worker.state)
                worker.interrupt()
                worker.join(5_000)
                assertFalse("Interrupted recovery operation should terminate", worker.isAlive)
                assertTrue("Interrupted maintenance admission should fail closed", failure.get() is IllegalStateException)
                assertTrue("Caller-provided recovery characters should be erased on every exit", secret.all { it == '\u0000' })
            }

            val restoreSecret = "restore-secret-123".toCharArray()
            assertSecretClearedWhenInterrupted(restoreSecret) {
                PortableSnapshotBackup(context).restore(java.io.ByteArrayInputStream(byteArrayOf()), restoreSecret, true)
            }
            val verifySecret = "verify-secret-1234".toCharArray()
            assertSecretClearedWhenInterrupted(verifySecret) {
                PortableSnapshotBackup(context).verify(java.io.ByteArrayInputStream(byteArrayOf()), verifySecret)
            }
        } finally {
            operation?.close()
        }
        assertNull("Interrupted maintenance must not strand the barrier", BusinessWriteBarrier.currentMaintenance())
    }

    @Test fun maintenanceBarrierRejectsAndRollsBackBusinessWritesThenReleases() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        val model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("barrier_tea", "Barrier Tea", "Chai", 1500, priceConfirmed = true)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("barrier_tea", 8, "synthetic maintenance baseline", "barrier-stock").contains("8 units"))
        assertTrue(model.saveCustomerProfile(CustomerProfile("barrier_customer", "Barrier Customer")).contains("profile saved"))
        assertTrue(model.apply("barrier-existing-order", ProposedCommand("create", null, "one Barrier Tea", "barrier_tea", 1)).contains("Order"))
        val existingOrder = model.allOrders().single()
        val rejected = BusinessWriteBarrier.duringMaintenance("test maintenance") {
            listOf(
                model.apply("barrier-rejected-command", ProposedCommand("create", null, "new tea", "barrier_tea", 1)),
                model.quickSale(listOf("barrier_tea" to 1), "cash", commandId = "barrier-rejected-quick-sale"),
                model.quickSaleSplit(listOf("barrier_tea" to 1), 500, "barrier_customer", "barrier-rejected-split-sale"),
                model.confirmOpeningStock("barrier_tea", 9, "should not post", "barrier-rejected-stock"),
                model.confirmPhysicalStockCounts(mapOf("barrier_tea" to 9), "should not post", "barrier-rejected-count"),
                model.saveProduct(TapriProduct("barrier_second", "Barrier Second", "Chai", 2000, priceConfirmed = true)),
                model.createPurchaseOrderDraft("missing_supplier", mapOf("barrier_tea" to 1), mapOf("barrier_tea" to 1000), "barrier-rejected-po"),
                model.recordExpense("miscellaneous", 100, "cash", "should not post", "barrier-rejected-expense"),
                model.recordCash(existingOrder.number, 500, "barrier-rejected-cash")
            )
        }
        assertEquals(9, rejected.size)
        assertTrue(rejected.all { it.contains("not recorded") })
        assertEquals(listOf(existingOrder), model.allOrders())
        assertTrue(model.products().any { it.productId == "barrier_tea" })
        assertFalse(model.products().any { it.productId == "barrier_second" })
        assertEquals(8, model.stockLevels()["barrier_tea"])
        assertTrue(model.expenseHistory().isEmpty())
        assertTrue(model.paymentHistory().isEmpty())
        assertEquals(listOf("barrier-stock:barrier_tea:opening-count"), model.stockMovements().map { it.movementId })
        assertEquals(null, BusinessWriteBarrier.currentMaintenance())
        assertTrue(model.apply("barrier-released", ProposedCommand("create", null, "new tea", "barrier_tea", 1)).contains("Order"))
        assertEquals(2, model.allOrders().size)
        model.close()
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun restoreJournalRecoversOriginalDatabaseAfterProcessStopsBeforeReplacement() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = SqliteCounterPersistence.DATABASE_NAME
        context.deleteDatabase(databaseName)
        val original = CounterModel(SqliteCounterPersistence(context))
        original.apply("journal-crash-original", ProposedCommand("create", null, "one chai", "chai", 1))
        val expectedOrder = original.allOrders().single()
        original.close()

        val active = context.getDatabasePath(databaseName)
        val previous = context.getDatabasePath("$databaseName.pre-restore")
        check(moveDatabaseFamilyForTest(active, previous))
        RestoreRecoveryJournal.markPending(context, databaseName, "synthetic-interrupted-restore")

        // Constructing the normal store runs startup recovery before opening SQLCipher.
        val recovered = CounterModel(SqliteCounterPersistence(context))
        assertEquals(1, recovered.allOrders().size)
        assertEquals(expectedOrder.number, recovered.allOrders().single().number)
        assertEquals(expectedOrder.salePaise, recovered.allOrders().single().salePaise)
        assertTrue(recovered.auditEvents().any { it.contains("journal-crash-original") })
        recovered.close()
        assertTrue("Recovery journal must be cleared after a successful rollback", !previous.exists())
        assertEquals(null, RestoreRecoveryJournal.preferences(context).getString("pending_restore:$databaseName", null))
        context.deleteDatabase(databaseName)
    }

    @Test fun restoreStartupRecoversAfterCrashHarnessProcessDiesAtDurableCutoverCheckpoint() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = SqliteCounterPersistence.DATABASE_NAME
        val token = java.util.UUID.randomUUID().toString()
        val marker = java.io.File(context.cacheDir, "restore-process-crash-$token.marker")
        val recoveryReport = java.io.File(context.cacheDir, "restore-process-recovered-$token.report")
        context.deleteDatabase(databaseName)
        marker.delete()
        recoveryReport.delete()

        val original = CounterModel(SqliteCounterPersistence(context))
        original.apply("real-process-crash-original", ProposedCommand("create", null, "one chai", "chai", 1))
        val expected = original.allOrders().single()
        original.close()

        fun bindHarness(): Pair<ServiceConnection, Messenger> {
            val connected = java.util.concurrent.CountDownLatch(1)
            var harness: Messenger? = null
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    harness = Messenger(service)
                    connected.countDown()
                }
                override fun onServiceDisconnected(name: ComponentName) = Unit
            }
            assertTrue(context.bindService(Intent(context, RestoreCrashHarnessService::class.java), connection, Context.BIND_AUTO_CREATE))
            assertTrue("Crash harness service must bind", connected.await(10, java.util.concurrent.TimeUnit.SECONDS))
            return connection to checkNotNull(harness)
        }

        val (crashConnection, crashHarness) = bindHarness()
        val crashMessage = Message.obtain(null, RestoreCrashHarnessService.WHAT_CRASH_AFTER_PRESERVE).apply {
            data = Bundle().apply {
                putString(RestoreCrashHarnessService.EXTRA_DATABASE_NAME, databaseName)
                putString(RestoreCrashHarnessService.EXTRA_TOKEN, token)
            }
        }
        runCatching { crashHarness.send(crashMessage) }

        val deadline = System.currentTimeMillis() + 15_000
        while (!marker.exists() && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertTrue("Crash harness must durably mark the recovery checkpoint", marker.exists())
        context.unbindService(crashConnection)
        val crashedPid = marker.readText(Charsets.US_ASCII).toInt()
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val processExitDeadline = System.currentTimeMillis() + 10_000
        while (activityManager.runningAppProcesses.orEmpty().any { it.pid == crashedPid } && System.currentTimeMillis() < processExitDeadline) Thread.sleep(50)
        assertFalse("Crash harness process must exit before recovery starts", activityManager.runningAppProcesses.orEmpty().any { it.pid == crashedPid })

        val active = context.getDatabasePath(databaseName)
        val previous = context.getDatabasePath("$databaseName.pre-restore")
        assertFalse("The cutover checkpoint must have no active database", active.exists())
        assertTrue("The original encrypted database must remain preserved", previous.exists())

        // A new process gets a fresh preferences cache and runs the ordinary startup recovery path.
        val (recoveryConnection, recoveryHarness) = bindHarness()
        val recoveryComplete = java.util.concurrent.CountDownLatch(1)
        val recoveryReply = Messenger(Handler(Looper.getMainLooper()) { message ->
            if (message.what == RestoreCrashHarnessService.WHAT_RECOVERY_COMPLETED) recoveryComplete.countDown()
            true
        })
        recoveryHarness.send(Message.obtain(null, RestoreCrashHarnessService.WHAT_RECOVER_AND_REPORT).apply {
            data = Bundle().apply { putString(RestoreCrashHarnessService.EXTRA_TOKEN, token) }
            replyTo = recoveryReply
        })
        assertTrue("Fresh process must complete startup recovery before disconnect", recoveryComplete.await(15, java.util.concurrent.TimeUnit.SECONDS))
        context.unbindService(recoveryConnection)
        val recoveryDeadline = System.currentTimeMillis() + 15_000
        while (!recoveryReport.exists() && System.currentTimeMillis() < recoveryDeadline) Thread.sleep(50)
        assertTrue("Fresh process must run startup recovery and report the restored business state", recoveryReport.exists())
        val report = recoveryReport.readText(Charsets.US_ASCII).lines()
        assertEquals(expected.number.toString(), report[0])
        assertEquals(expected.salePaise.toString(), report[1])
        assertEquals("1", report[2])
        assertEquals("true", report[3])
        assertEquals("false", report[4])
        assertEquals("true", report[5])
        assertEquals("false", report[6])
        assertEquals("false", report[7])

        // Reopen in the test process too, proving the recovered encrypted database is usable.
        val recovered = CounterModel(SqliteCounterPersistence(context))
        assertEquals(expected.number, recovered.allOrders().single().number)
        assertEquals(expected.salePaise, recovered.allOrders().single().salePaise)
        assertTrue(recovered.auditEvents().any { it.contains("real-process-crash-original") })
        recovered.close()
        assertTrue("Recovery should consume the previous-store staging file", !previous.exists())
        assertTrue(recoveryReport.delete())
        assertTrue(marker.delete())
        context.deleteDatabase(databaseName)
    }

    @Test fun restoreStartupRollsBackReplacementAfterCrashBeforeCommitMarker() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = SqliteCounterPersistence.DATABASE_NAME
        val token = java.util.UUID.randomUUID().toString()
        val stagedName = "$databaseName.crash-staged-$token"
        val marker = java.io.File(context.cacheDir, "restore-process-crash-$token.marker")
        val recoveryReport = java.io.File(context.cacheDir, "restore-process-recovered-$token.report")
        val active = context.getDatabasePath(databaseName)
        val previous = context.getDatabasePath("$databaseName.pre-restore")
        val interrupted = context.getDatabasePath("$databaseName.restore-interrupted")
        val staged = context.getDatabasePath(stagedName)
        context.deleteDatabase(databaseName)
        context.deleteDatabase(stagedName)
        context.deleteDatabase(previous.name)
        context.deleteDatabase(interrupted.name)
        marker.delete()
        recoveryReport.delete()

        val original = CounterModel(SqliteCounterPersistence(context))
        original.apply("real-process-crash-original", ProposedCommand("create", null, "one chai", "chai", 1))
        val originalOrder = original.allOrders().single()
        original.close()
        val localPassphrase = SecureDatabaseKeyManager(context, active, "default").getOrCreatePassphrase()
        val stagedStore = SqliteCounterPersistence(
            context, localPassphrase.copyOf(), stagedName, context.applicationContext,
            false, CounterPersistenceFaultInjector { }
        )
        val replacement = CounterModel(stagedStore)
        replacement.apply("real-process-crash-replacement", ProposedCommand("create", null, "two samosa", "samosa", 2))
        val replacementOrder = replacement.allOrders().single()
        replacement.close()
        assertTrue(staged.exists())

        fun bindHarness(): Pair<ServiceConnection, Messenger> {
            val connected = java.util.concurrent.CountDownLatch(1)
            var harness: Messenger? = null
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, service: IBinder) {
                    harness = Messenger(service)
                    connected.countDown()
                }
                override fun onServiceDisconnected(name: ComponentName) = Unit
            }
            assertTrue(context.bindService(Intent(context, RestoreCrashHarnessService::class.java), connection, Context.BIND_AUTO_CREATE))
            assertTrue("Crash harness service must bind", connected.await(10, java.util.concurrent.TimeUnit.SECONDS))
            return connection to checkNotNull(harness)
        }

        val (crashConnection, crashHarness) = bindHarness()
        val crashMessage = Message.obtain(null, RestoreCrashHarnessService.WHAT_CRASH_AFTER_REPLACEMENT).apply {
            data = Bundle().apply {
                putString(RestoreCrashHarnessService.EXTRA_DATABASE_NAME, databaseName)
                putString(RestoreCrashHarnessService.EXTRA_STAGED_DATABASE_NAME, stagedName)
                putString(RestoreCrashHarnessService.EXTRA_TOKEN, token)
            }
        }
        runCatching { crashHarness.send(crashMessage) }
        val deadline = System.currentTimeMillis() + 15_000
        while (!marker.exists() && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertTrue("Replacement checkpoint must be durable before process exit", marker.exists())
        context.unbindService(crashConnection)
        val crashedPid = marker.readText(Charsets.US_ASCII).toInt()
        val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        val processExitDeadline = System.currentTimeMillis() + 10_000
        while (activityManager.runningAppProcesses.orEmpty().any { it.pid == crashedPid } && System.currentTimeMillis() < processExitDeadline) Thread.sleep(50)
        assertFalse("Replacement process must exit before startup recovery", activityManager.runningAppProcesses.orEmpty().any { it.pid == crashedPid })
        assertTrue("Activated replacement database must exist at the crash checkpoint", active.exists())
        assertTrue("Previous encrypted database must remain available for rollback", previous.exists())

        val (recoveryConnection, recoveryHarness) = bindHarness()
        val recoveryComplete = java.util.concurrent.CountDownLatch(1)
        val recoveryReply = Messenger(Handler(Looper.getMainLooper()) { message ->
            if (message.what == RestoreCrashHarnessService.WHAT_RECOVERY_COMPLETED) recoveryComplete.countDown()
            true
        })
        recoveryHarness.send(Message.obtain(null, RestoreCrashHarnessService.WHAT_RECOVER_AND_REPORT).apply {
            data = Bundle().apply { putString(RestoreCrashHarnessService.EXTRA_TOKEN, token) }
            replyTo = recoveryReply
        })
        assertTrue("Fresh process must complete rollback recovery before disconnect", recoveryComplete.await(15, java.util.concurrent.TimeUnit.SECONDS))
        context.unbindService(recoveryConnection)
        val recoveryDeadline = System.currentTimeMillis() + 15_000
        while (!recoveryReport.exists() && System.currentTimeMillis() < recoveryDeadline) Thread.sleep(50)
        assertTrue("Fresh process must recover original data", recoveryReport.exists())

        val report = recoveryReport.readText(Charsets.US_ASCII).lines()
        assertEquals(originalOrder.number.toString(), report[0])
        assertEquals(originalOrder.salePaise.toString(), report[1])
        assertEquals("1", report[2])
        assertEquals("true", report[3])
        assertEquals("false", report[4])
        assertEquals("true", report[5])
        assertEquals("false", report[6])
        assertEquals("true", report[7])

        val restored = CounterModel(SqliteCounterPersistence(context))
        assertEquals(originalOrder.number, restored.allOrders().single().number)
        assertTrue(restored.auditEvents().any { it.contains("real-process-crash-original") })
        restored.close()
        val interruptedStore = SqliteCounterPersistence(
            context, localPassphrase.copyOf(), interrupted.name, context.applicationContext,
            false, CounterPersistenceFaultInjector { }
        )
        val preservedReplacement = CounterModel(interruptedStore)
        assertEquals(replacementOrder.number, preservedReplacement.allOrders().single().number)
        assertTrue(preservedReplacement.auditEvents().any { it.contains("real-process-crash-replacement") })
        preservedReplacement.close()

        localPassphrase.fill(0)
        assertTrue("Recovery report cleanup should succeed", recoveryReport.delete())
        assertTrue("Crash marker cleanup should succeed", marker.delete())
        context.deleteDatabase(databaseName)
        context.deleteDatabase(interrupted.name)
        context.deleteDatabase(stagedName)
    }

    @Test fun restoreJournalPreservesAllCopiesWhenInterruptedArchiveAlreadyExists() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        listOf("", "-wal", "-shm", "-journal").forEach { collisionSuffix ->
            val databaseName = "cat051_restore_collision_${java.util.UUID.randomUUID()}.db"
            val active = context.getDatabasePath(databaseName)
            val previous = context.getDatabasePath("$databaseName.pre-restore")
            val interrupted = context.getDatabasePath("$databaseName.restore-interrupted")
            val collision = java.io.File(interrupted.path + collisionSuffix)
            val pendingId = "synthetic-collision-${java.util.UUID.randomUUID()}"
            val activeBytes = "active-candidate".toByteArray(Charsets.US_ASCII)
            val previousBytes = "verified-previous".toByteArray(Charsets.US_ASCII)
            val interruptedBytes = "earlier-interrupted-copy".toByteArray(Charsets.US_ASCII)
            active.writeBytes(activeBytes)
            previous.writeBytes(previousBytes)
            collision.writeBytes(interruptedBytes)
            RestoreRecoveryJournal.markPending(context, databaseName, pendingId)

            try {
                val failure = runCatching { RestoreRecoveryJournal.recover(context, databaseName) }.exceptionOrNull()
                assertNotNull("Recovery must stop rather than deleting an earlier interrupted archive ($collisionSuffix)", failure)
                assertTrue(failure?.message.orEmpty().contains("earlier interrupted restore archive"))
                assertArrayEquals(activeBytes, active.readBytes())
                assertArrayEquals(previousBytes, previous.readBytes())
                assertArrayEquals(interruptedBytes, collision.readBytes())
                assertEquals(pendingId, RestoreRecoveryJournal.preferences(context).getString("pending_restore:$databaseName", null))
            } finally {
                RestoreRecoveryJournal.clearPending(context, databaseName)
                listOf(active, previous, interrupted, java.io.File(interrupted.path + "-wal"),
                    java.io.File(interrupted.path + "-shm"), java.io.File(interrupted.path + "-journal")).forEach { it.delete() }
            }
        }
    }

    @Test fun restoreJournalFinalizesVerifiedReplacementAfterCommitMarker() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = SqliteCounterPersistence.DATABASE_NAME
        context.deleteDatabase(databaseName)
        val model = CounterModel(SqliteCounterPersistence(context))
        model.apply("journal-commit-order", ProposedCommand("create", null, "two samosa", "samosa", 2))
        val expected = model.allOrders().single()
        model.close()

        val active = context.getDatabasePath(databaseName)
        val previous = context.getDatabasePath("$databaseName.pre-restore")
        active.copyTo(previous, overwrite = false)
        val snapshotId = "synthetic-verified-restore"
        RestoreRecoveryJournal.markPending(context, databaseName, snapshotId)
        RestoreRecoveryJournal.recordCommitted(context, databaseName, snapshotId)

        val recovered = CounterModel(SqliteCounterPersistence(context))
        assertEquals(1, recovered.allOrders().size)
        assertEquals(expected.number, recovered.allOrders().single().number)
        assertEquals(expected.salePaise, recovered.allOrders().single().salePaise)
        assertTrue(recovered.auditEvents().any { it.contains("journal-commit-order") })
        recovered.close()
        assertTrue("Committed recovery should remove the redundant previous database", !previous.exists())
        assertEquals(null, RestoreRecoveryJournal.preferences(context).getString("pending_restore:$databaseName", null))
        context.deleteDatabase(databaseName)
    }

    @Test fun restoreJournalRollsBackActivatedDatabaseWhenProcessStopsBeforeCommitMarker() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val databaseName = SqliteCounterPersistence.DATABASE_NAME
        context.deleteDatabase(databaseName)

        val original = CounterModel(SqliteCounterPersistence(context))
        original.apply("journal-precommit-original", ProposedCommand("create", null, "one chai", "chai", 1))
        val originalOrder = original.allOrders().single()
        original.close()

        val active = context.getDatabasePath(databaseName)
        val existingPassphrase = SecureDatabaseKeyManager(context, active, "default").getOrCreatePassphrase()
        val previous = context.getDatabasePath("$databaseName.pre-restore")
        val interrupted = context.getDatabasePath("$databaseName.restore-interrupted")
        check(moveDatabaseFamilyForTest(active, previous))

        // Simulate the staged snapshot already being activated while its durable journal
        // still has no committed marker, the state left by abrupt process death at cutover.
        val replacementStore = SqliteCounterPersistence(
            context, existingPassphrase.copyOf(), databaseName, context.applicationContext,
            false, CounterPersistenceFaultInjector { }
        )
        existingPassphrase.fill(0)
        val replacement = CounterModel(replacementStore)
        replacement.apply("journal-precommit-replacement", ProposedCommand("create", null, "two samosa", "samosa", 2))
        replacement.close()
        assertTrue(active.exists())
        assertTrue(previous.exists())
        RestoreRecoveryJournal.markPending(context, databaseName, "synthetic-stopped-before-commit")

        val recovered = CounterModel(SqliteCounterPersistence(context))
        assertEquals(1, recovered.allOrders().size)
        assertEquals(originalOrder.number, recovered.allOrders().single().number)
        assertEquals(originalOrder.salePaise, recovered.allOrders().single().salePaise)
        assertTrue(recovered.auditEvents().any { it.contains("journal-precommit-original") })
        recovered.close()

        assertTrue("Uncommitted replacement must be preserved for diagnosis", interrupted.exists())
        assertTrue("Original encrypted store must become active again", active.exists())
        assertTrue("Previous-store staging file should be consumed after rollback", !previous.exists())
        assertEquals(null, RestoreRecoveryJournal.preferences(context).getString("pending_restore:$databaseName", null))
        context.deleteDatabase(databaseName)
        interrupted.delete()
        java.io.File(interrupted.path + "-wal").delete()
        java.io.File(interrupted.path + "-shm").delete()
        java.io.File(interrupted.path + "-journal").delete()
    }

    private fun moveDatabaseFamilyForTest(from: java.io.File, to: java.io.File): Boolean {
        val moved = mutableListOf<Pair<java.io.File, java.io.File>>()
        for (suffix in listOf("-wal", "-shm", "-journal", "")) {
            val source = java.io.File(from.path + suffix)
            if (!source.exists()) continue
            val destination = java.io.File(to.path + suffix)
            if (!source.renameTo(destination)) {
                moved.asReversed().forEach { (old, new) -> new.renameTo(old) }
                return false
            }
            moved += source to destination
        }
        return true
    }

    @Test fun verifiedBackupRestoresSyntheticFinancialHistoryIntoSeparateStoreWithNewLocalKey() {
        LocalSessionState.establish("Synthetic morning")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val sourceContext = instrumentation.targetContext
        val isolatedContext = sourceContext
        val isolatedDatabase = "cat051_clean_install.db"
        val isolatedNamespace = "cat051-clean-install"
        sourceContext.deleteDatabase("chai_tapri_counter.db")
        isolatedContext.deleteDatabase(isolatedDatabase)
        assertTrue(LocalStaffAuth.create(sourceContext, "recovery_receiver", "Synthetic Receiver", StaffRole.CASHIER, "654321".toCharArray()))

        val source = CounterModel(SqliteCounterPersistence(sourceContext), setOf("chai"))
        assertTrue(source.saveCustomerProfile(CustomerProfile("pilot-customer", "Synthetic Customer", "+919900112233", true)).contains("saved"))
        assertTrue(source.confirmOpeningStock("chai", 100, "synthetic initial count", "clean-stock-chai").contains("100 units"))
        assertTrue(source.confirmOpeningStock("samosa", 100, "synthetic initial count", "clean-stock-samosa").contains("100 units"))
        source.apply("clean-create-1", ProposedCommand("create", null, "two chai", "chai", 2))
        val firstOrder = source.allOrders().single().number
        source.apply("clean-ready-1", ProposedCommand("ready", firstOrder, "ready", expectedRevision = source.allOrders().single().revision))
        source.apply("clean-given-1", ProposedCommand("given", firstOrder, "given", expectedRevision = source.allOrders().single().revision))
        source.recordCash(firstOrder, 1000, "clean-cash-1", source.allOrders().single().revision)
        source.recordUdhar(firstOrder, "pilot-customer", "clean-credit-1", 2000, source.allOrders().single().revision)
        source.repayCredit("pilot-customer", 500, "clean-repay-1")
        source.refundItems(firstOrder, mapOf("chai" to 1), "sealed return", mapOf("chai" to "restock"), true, "clean-refund-1", source.allOrders().single().revision)
        source.apply("clean-create-2", ProposedCommand("create", null, "one samosa", "samosa", 1))
        val secondOrder = source.allOrders().first().number
        source.apply("clean-ready-2", ProposedCommand("ready", secondOrder, "ready", expectedRevision = source.allOrders().first().revision))
        source.apply("clean-given-2", ProposedCommand("given", secondOrder, "given", expectedRevision = source.allOrders().first().revision))
        source.apply("clean-upi-pending-2", ProposedCommand("upi", secondOrder, "UPI pending", expectedRevision = source.allOrders().first().revision))
        assertTrue(source.startAuthenticatedStaffShift(5_000, "clean-drawer-open").contains("Shift started"))
        assertTrue(source.quickSale(listOf("chai" to 1), "cash", commandId = "clean-drawer-sale").startsWith("Quick sale"))
        val senderActorId = LocalSessionState.actorId
        assertTrue(source.endStaffShift(6_200, "Synthetic Receiver", "synthetic recount follow-up", "clean-drawer-close", "recovery_receiver").contains("unresolved variance"))
        assertTrue(source.recordCashClosingReview("clean-drawer-open", "synthetic recount follow-up", "clean-drawer-review").contains("review recorded"))
        assertTrue(source.recordExpense("utilities", 2_550, "upi", "synthetic recovery expense", "clean-expense-1").startsWith("Expense recorded"))
        val sourceExpenseTime = source.expenseHistory().single().recordedAtEpochMs
        assertNotNull(sourceExpenseTime)
        LocalSessionState.establishStaff("recovery_receiver", "Synthetic Receiver", StaffRole.CASHIER)
        assertTrue(source.acknowledgeStaffHandover("clean-drawer-open", 6_150, "clean-drawer-received").contains("unresolved difference"))
        source.close()

        val recoverySecret = "separate-sandbox-recovery-2026".toCharArray()
        val backupBytes = java.io.ByteArrayOutputStream()
        PortableSnapshotBackup(sourceContext).export(backupBytes, recoverySecret.copyOf())
        val portable = backupBytes.toByteArray()
        if (InstrumentationRegistry.getArguments().getString("cat051b.saveRichBackup") == "true") {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, "cat051b-full-synthetic-${System.currentTimeMillis()}.ctbackup")
                put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = sourceContext.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("Could not create the synthetic recovery-drill backup in Downloads.")
            try {
                sourceContext.contentResolver.openOutputStream(uri, "w")!!.use { it.write(portable) }
                sourceContext.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                System.out.println("CAT-051B rich synthetic snapshot saved to $uri")
            } catch (failure: Throwable) {
                sourceContext.contentResolver.delete(uri, null, null)
                throw failure
            }
        }
        val verified = PortableSnapshotBackup(isolatedContext, isolatedDatabase, isolatedNamespace).verify(portable.inputStream(), recoverySecret.copyOf())
        assertEquals(SqliteCounterPersistence.DATABASE_VERSION, verified.schemaVersion)
        PortableSnapshotBackup(isolatedContext, isolatedDatabase, isolatedNamespace).restore(portable.inputStream(), recoverySecret.copyOf(), true)

        val restoredStore = SqliteCounterPersistence(isolatedContext, isolatedDatabase, isolatedNamespace)
        val restored = CounterModel(restoredStore, setOf("chai"))
        assertEquals(3, restored.allOrders().size)
        val restoredSale = restored.allOrders().single { it.number == firstOrder }
        assertEquals(1500, restoredSale.paidPaise)
        assertEquals(1500, restoredSale.creditReversedPaise)
        assertEquals(1, restoredSale.lines.single { it.productId == "chai" }.refundedQuantity)
        assertEquals(0, restored.creditBalance("pilot-customer"))
        assertEquals("Synthetic Customer", restored.customerProfiles().single { it.customerId == "pilot-customer" }.displayName)
        assertEquals("+919900112233", restored.customerProfiles().single { it.customerId == "pilot-customer" }.phone)
        assertEquals(1, restored.creditRepayments().size)
        assertEquals(2_550, restored.expenseHistory().single().amountPaise)
        assertEquals(sourceExpenseTime, restored.expenseHistory().single().recordedAtEpochMs)
        assertEquals(1, restored.paymentHistory().count { it.kind == "credit_reversal" })
        assertEquals(1, restored.paymentHistory().count { it.method == "upi" && it.status == "pending" })
        assertEquals(1, restored.stockMovements().count { it.reason == "sale_refund_restock" })
        assertEquals(98, restored.stockLevels()["chai"])
        assertEquals(6_500L, restored.expectedCashPaise("clean-drawer-open"))
        assertEquals(6_200, restored.cashDrawerHistory().first().closingCashPaise)
        assertEquals("Synthetic morning", restored.cashDrawerHistory().first().staffLabel)
        assertEquals(senderActorId, restored.cashDrawerHistory().first().staffActorId)
        assertEquals("recovery_receiver", restored.cashDrawerHistory().first().handoverToStaffId)
        assertEquals(6_150, restored.cashDrawerHistory().first().handoverReceivedCashPaise)
        assertNotNull(restored.cashDrawerHistory().first().handoverReceivedAt)
        assertTrue(restored.auditRecords().any { it.event.contains("staff_shift.handover_received") && it.actorId == "recovery_receiver" })
        assertEquals("Synthetic Receiver", restored.cashDrawerHistory().first().handoverToLabel)
        assertEquals("synthetic recount follow-up", restored.cashDrawerHistory().first().handoverNote)
        assertEquals("synthetic recount follow-up", restored.closingReview("clean-drawer-open")?.note)
        assertEquals(1, restored.sessionPaymentEntries("clean-drawer-open").count { it.kind == "order_collection" && it.amountPaise == 1500 })
        assertTrue(restored.auditEvents().any { it.contains("clean-drawer-review") })
        assertTrue(restored.auditEvents().any { it.contains("clean-refund-1") })
        restoredStore.readableDatabase.use { db ->
            fun count(table: String) = db.rawQuery("SELECT COUNT(*) FROM $table", null).use { it.moveToFirst(); it.getInt(0) }
            assertEquals(count("command_receipts"), count("sync_outbox"))
            assertEquals(restored.auditEvents().size, count("audit_events"))
            assertEquals(restored.paymentHistory().size, count("payment_entries"))
        }
        assertEquals("Duplicate command ignored.", restored.apply("clean-given-1", ProposedCommand("given", firstOrder, "given")))
        restored.close()

        val sourceKey = SecureDatabaseKeyManager(sourceContext, sourceContext.getDatabasePath("chai_tapri_counter.db")).getOrCreatePassphrase()
        val restoredKey = SecureDatabaseKeyManager(isolatedContext, isolatedContext.getDatabasePath(isolatedDatabase), isolatedNamespace).getOrCreatePassphrase()
        assertTrue(!sourceKey.contentEquals(restoredKey))
        sourceKey.fill(0); restoredKey.fill(0); recoverySecret.fill('\u0000')
        sourceContext.deleteDatabase("chai_tapri_counter.db")
        isolatedContext.deleteDatabase(isolatedDatabase)
    }

    @Test fun authenticatedBackupFromAnotherShopCannotReplaceExistingBusinessData() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")

        val source = CounterModel(SqliteCounterPersistence(context))
        source.apply("identity-source-order", ProposedCommand("create", null, "one chai", "chai", 1))
        source.close()
        val sourceIdentity = SqliteCounterPersistence(context).use { it.shopIdentity() }
        val secret = "shop-identity-recovery-2026".toCharArray()
        val backup = java.io.ByteArrayOutputStream()
        PortableSnapshotBackup(context).export(backup, secret.copyOf())

        context.deleteDatabase("chai_tapri_counter.db")
        val otherShop = CounterModel(SqliteCounterPersistence(context))
        otherShop.apply("identity-other-order", ProposedCommand("create", null, "one samosa", "samosa", 1))
        otherShop.close()
        val otherIdentity = SqliteCounterPersistence(context).use { it.shopIdentity() }
        assertTrue(sourceIdentity != otherIdentity)

        try {
            PortableSnapshotBackup(context).verify(backup.toByteArray().inputStream(), secret.copyOf())
            throw AssertionError("Preflight verification must reject another shop before replacement confirmation")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message.orEmpty().contains("different or unverified shop identity"))
        }
        val afterRejectedPreflight = CounterModel(SqliteCounterPersistence(context))
        assertEquals("Preflight identity rejection must preserve active records", 1, afterRejectedPreflight.allOrders().size)
        assertTrue(afterRejectedPreflight.allOrders().single().items.contains("Samosa"))
        afterRejectedPreflight.close()

        try {
            PortableSnapshotBackup(context).restore(backup.toByteArray().inputStream(), secret.copyOf(), true)
            throw AssertionError("An authenticated backup from another shop must not replace active business records")
        } catch (error: IllegalArgumentException) {
            assertTrue(error.message.orEmpty().contains("different or unverified shop identity"))
        }
        val afterRejectedRestore = CounterModel(SqliteCounterPersistence(context))
        assertEquals(1, afterRejectedRestore.allOrders().size)
        assertTrue(afterRejectedRestore.allOrders().single().items.contains("Samosa"))
        afterRejectedRestore.close()
        secret.fill('\u0000')
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun orderStockAuditAndIdempotencySurviveStoreRecreationAndV1Migration() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase("chai_tapri_counter.db")
        createVersionOneStore(context)

        val first = CounterModel(SqliteCounterPersistence(context), setOf("cutting_chai"))
        val outboxStore = SqliteCounterPersistence(context)
        outboxStore.readableDatabase.rawQuery("SELECT event_id,command_id,status,payload_version,payload_json,blocked_reason FROM sync_outbox WHERE command_id='legacy-command-1'", null).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(java.util.UUID.fromString(cursor.getString(0)).toString(), cursor.getString(0))
            assertEquals("legacy-command-1", cursor.getString(1))
            assertEquals("blocked_contract", cursor.getString(2))
            assertTrue(cursor.isNull(3)); assertTrue(cursor.isNull(4))
            assertEquals("legacy_payload_unavailable", cursor.getString(5))
        }
        outboxStore.close()
        first.apply("sqlite-create", first.parse("Naya order, do cutting chai")!!)
        first.apply("sqlite-ready", first.parse("Order 12 ready hai")!!)
        first.apply("sqlite-given", first.parse("Order 12 de diya")!!)
        first.apply("sqlite-cash", first.parse("Order 12 ka 20 cash mila")!!)
        first.apply("sqlite-create-13", first.parse("New order, one samosa")!!)
        first.apply("sqlite-ready-13", first.parse("Order 13 ready hai")!!)
        first.apply("sqlite-given-13", first.parse("Order 13 de diya")!!)
        first.apply("sqlite-upi-13", first.parse("Order 13 UPI pending")!!)
        first.refundOrder(13, "cancel uncollected UPI attempt", "not_restocked", false, "sqlite-refund-13")
        first.apply("sqlite-create-14", first.parse("New order, one chai")!!)
        first.apply("sqlite-ready-14", first.parse("Order 14 ready hai")!!)
        first.apply("sqlite-given-14", first.parse("Order 14 de diya")!!)
        first.recordUdhar(14,"customer-1","sqlite-udhar-14")
        first.repayCredit("customer-1",500,"sqlite-repay-14")
        first.apply("sqlite-create-15", first.parse("New order, do cutting chai")!!)
        first.apply("sqlite-ready-15", first.parse("Order 15 ready hai")!!)
        first.apply("sqlite-given-15", first.parse("Order 15 de diya")!!)
        first.recordCash(15,1200,"sqlite-cash-15")
        first.recordUdhar(15,"customer-2","sqlite-credit-15",800)
        first.repayCredit("customer-2",300,"sqlite-repay-15")
        assertTrue(first.refundOrder(15,"customer return","restock",true,"sqlite-refund-15").contains("Refund"))
        assertEquals(98, first.stockLevels()["cutting_chai"])
        assertEquals(99, first.stockLevels()["samosa"])
        assertEquals(99, first.stockLevels()["chai"])
        first.close()

        val reopened = CounterModel(SqliteCounterPersistence(context))
        assertEquals(5, reopened.allOrders().size)
        assertEquals(Fulfillment.GIVEN, reopened.allOrders().single { it.number == 11 }.fulfillment)
        val cashOrder = reopened.allOrders().single { it.number == 12 }
        val upiOrder = reopened.allOrders().single { it.number == 13 }
        val creditOrder = reopened.allOrders().single { it.number == 14 }
        val refundedOrder = reopened.allOrders().single { it.number == 15 }
        assertEquals(Fulfillment.GIVEN, cashOrder.fulfillment)
        assertEquals(Payment.STAFF_DECLARED, cashOrder.payment)
        assertEquals(Fulfillment.GIVEN, upiOrder.fulfillment)
        assertEquals(Payment.CANCELLED, upiOrder.payment)
        assertEquals(Payment.SPLIT,creditOrder.payment)
        assertEquals(Payment.REFUNDED,refundedOrder.payment)
        assertTrue(refundedOrder.voided)
        assertEquals(2000,refundedOrder.refundedPaise)
        assertEquals(98, reopened.stockLevels()["cutting_chai"])
        assertEquals(99, reopened.stockLevels()["samosa"])
        assertEquals(5, reopened.stockMovements().size)
        assertEquals(1000,reopened.creditBalance("customer-1"))
        assertEquals(0,reopened.creditBalance("customer-2"))
        assertEquals(2,reopened.creditRepayments().size)
        assertEquals(5, reopened.paymentHistory().count { it.method == "cash" })
        assertEquals(2, reopened.paymentHistory().count { it.method == "upi" })
        assertEquals(3, reopened.paymentHistory().count { it.method == "udhar" })
        assertEquals("pending", reopened.paymentHistory().single { it.method == "upi" && it.status == "pending" }.status)
        val cancelledAttempt = reopened.paymentHistory().single { it.kind == "payment_attempt_cancelled" }
        assertEquals(reopened.paymentHistory().single { it.method == "upi" && it.status == "pending" }.entryId, cancelledAttempt.relatedEntryId)
        assertEquals(10, reopened.paymentHistory().size)
        assertTrue(reopened.auditEvents().any { it.contains("order.created") })
        assertEquals("Duplicate command ignored.", reopened.apply("sqlite-given", reopened.parse("Order 12 de diya")!!))
        assertEquals(98, reopened.stockLevels()["cutting_chai"])
        reopened.close()

        val strictAfterLegacyUpgrade = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        val preservedLegacyCount = strictAfterLegacyUpgrade.stockLevels()["cutting_chai"]
        assertEquals(false, strictAfterLegacyUpgrade.isStockConfirmed("cutting_chai"))
        assertTrue(strictAfterLegacyUpgrade.saveProduct(TapriProduct("cutting_chai", "Cutting Chai", "Chai", 1000, true, true, true)).startsWith("Product saved"))
        assertTrue(strictAfterLegacyUpgrade.quickSale(listOf("cutting_chai" to 1), "cash", commandId = "legacy-stock-unconfirmed").contains("Opening stock has not been physically confirmed"))
        assertEquals(preservedLegacyCount, strictAfterLegacyUpgrade.stockLevels()["cutting_chai"])
        strictAfterLegacyUpgrade.close()
        context.deleteDatabase("chai_tapri_counter.db")
    }

    @Test fun estimatedCostSnapshotSurvivesCatalogueEditsRestartAndV25Migration() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
        val persistence = SqliteCounterPersistence(context)
        var model = CounterModel(persistence, requireConfiguredProducts = true)
        assertTrue(model.saveProduct(TapriProduct("cost_test_tea", "Cost Test Tea", "Tea", 1500, true, true, true,
            estimatedUnitCostPaise = 425)).startsWith("Product saved"))
        assertTrue(model.confirmOpeningStock("cost_test_tea", 10, "synthetic cost snapshot test", "cost-test-opening").contains("10 units"))
        assertTrue(model.quickSale(listOf("cost_test_tea" to 2), "cash", commandId = "cost-test-sale").contains("Quick sale"))
        val saleBeforeEdit = model.allOrders().single().lines.single()
        assertEquals(425, saleBeforeEdit.estimatedUnitCostPaise)
        assertEquals(850L, saleBeforeEdit.estimatedCostPaise)
        val saleEvent = persistence.loadPendingSyncEvents(50).single { it.commandId == "cost-test-sale" }
        assertTrue(saleEvent.payloadJson!!.contains("\"estimatedUnitCostPaise\":425"))
        assertTrue(model.saveProduct(model.products().single { it.productId == "cost_test_tea" }.copy(estimatedUnitCostPaise = 500)).startsWith("Product saved"))
        model.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(500, model.products().single { it.productId == "cost_test_tea" }.estimatedUnitCostPaise)
        assertEquals(425, model.allOrders().single().lines.single().estimatedUnitCostPaise)
        assertEquals(3000, model.allOrders().single().salePaise)
        model.close()

        val legacy = SqliteCounterPersistence(context)
        legacy.writableDatabase.execSQL("ALTER TABLE product_catalog DROP COLUMN estimated_unit_cost_paise")
        legacy.writableDatabase.execSQL("ALTER TABLE order_lines DROP COLUMN estimated_unit_cost_paise")
        legacy.writableDatabase.version = 25
        legacy.close()

        model = CounterModel(SqliteCounterPersistence(context), requireConfiguredProducts = true)
        assertEquals(SqliteCounterPersistence.DATABASE_VERSION, SqliteCounterPersistence(context).use { it.readableDatabase.version })
        assertNull(model.products().single { it.productId == "cost_test_tea" }.estimatedUnitCostPaise)
        assertNull(model.allOrders().single().lines.single().estimatedUnitCostPaise)
        assertEquals(3000, model.allOrders().single().salePaise)
        model.close()
        context.deleteDatabase(SqliteCounterPersistence.DATABASE_NAME)
    }

    private fun createVersionOneStore(context: android.content.Context) {
        val db = context.openOrCreateDatabase("chai_tapri_counter.db", android.content.Context.MODE_PRIVATE, null)
        db.execSQL("CREATE TABLE orders(order_no INTEGER PRIMARY KEY, fulfillment TEXT NOT NULL, payment TEXT NOT NULL, paid_paise INTEGER NOT NULL, sale_posted INTEGER NOT NULL, cancel_reason TEXT, revision INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE order_lines(order_no INTEGER NOT NULL, product_id TEXT NOT NULL, name TEXT NOT NULL, quantity INTEGER NOT NULL, delivered_quantity INTEGER NOT NULL DEFAULT 0, unit_price_paise INTEGER NOT NULL, PRIMARY KEY(order_no, product_id))")
        db.execSQL("CREATE TABLE stock(product_id TEXT PRIMARY KEY, quantity INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE metadata(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.execSQL("CREATE TABLE command_receipts(command_id TEXT PRIMARY KEY, result TEXT NOT NULL, committed_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE audit_events(event_id TEXT PRIMARY KEY, command_id TEXT NOT NULL, event TEXT NOT NULL, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE stock_movements(movement_id TEXT PRIMARY KEY, command_id TEXT NOT NULL, product_id TEXT NOT NULL, quantity_delta INTEGER NOT NULL, reason TEXT NOT NULL, order_no INTEGER, created_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE customer_credit(credit_id TEXT PRIMARY KEY, customer_id TEXT NOT NULL, order_no INTEGER NOT NULL, amount_paise INTEGER NOT NULL, repaid_paise INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE credit_repayments(repayment_id TEXT PRIMARY KEY, customer_id TEXT NOT NULL, amount_paise INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE sync_outbox(event_id TEXT PRIMARY KEY, command_id TEXT NOT NULL, status TEXT NOT NULL DEFAULT 'pending', created_at INTEGER NOT NULL)")
        db.insertOrThrow("sync_outbox", null, ContentValues().apply { put("event_id", "legacy-command-1"); put("command_id", "legacy-command-1"); put("status", "pending"); put("created_at", 1L) })
        db.insertOrThrow("metadata", null, ContentValues().apply { put("key", "next_order_number"); put("value", "12") })
        db.insertOrThrow("orders", null, ContentValues().apply {
            put("order_no", 11); put("fulfillment", "GIVEN"); put("payment", "STAFF_DECLARED"); put("paid_paise", 1000)
            put("sale_posted", 1); put("revision", 2)
        })
        db.insertOrThrow("order_lines", null, ContentValues().apply {
            put("order_no", 11); put("product_id", "coffee"); put("name", "Coffee"); put("quantity", 1)
            put("delivered_quantity", 1); put("unit_price_paise", 1000)
        })
        listOf("cutting_chai", "chai", "samosa").forEach { product ->
            db.insertOrThrow("stock", null, ContentValues().apply { put("product_id", product); put("quantity", 100) })
        }
        db.insertOrThrow("stock", null, ContentValues().apply { put("product_id", "coffee"); put("quantity", 99) })
        db.version = 1
        db.close()
    }
}
