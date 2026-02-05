package com.v2ray.ang.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SearchView
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import com.google.android.material.navigation.NavigationView
import com.google.android.material.tabs.TabLayout
import com.v2ray.ang.AppConfig
import com.v2ray.ang.AppConfig.VPN
import com.v2ray.ang.R
import com.v2ray.ang.databinding.ActivityMainBinding
import com.v2ray.ang.dto.EConfigType
import com.v2ray.ang.dto.ProfileItem
import com.v2ray.ang.extension.toast
import com.v2ray.ang.extension.toastError
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.MigrateManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.helper.SimpleItemTouchHelperCallback
import com.v2ray.ang.handler.V2RayServiceManager
import com.v2ray.ang.util.Utils
import com.v2ray.ang.viewmodel.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import androidx.core.net.toUri
import com.v2ray.ang.service.V2RayVpnService.Companion.initializeDefaultPerAppProxy

class MainActivity : BaseActivity(), NavigationView.OnNavigationItemSelectedListener {
    private val binding by lazy {
        ActivityMainBinding.inflate(layoutInflater)
    }

    private val adapter by lazy { MainRecyclerAdapter(this) }
    private val requestVpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) {
            startV2Ray()
        }
    }
    private val requestSubSettingActivity = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        initGroupTab()
    }
    private val tabGroupListener = object : TabLayout.OnTabSelectedListener {
        override fun onTabSelected(tab: TabLayout.Tab?) {
            val selectId = tab?.tag.toString()
            if (selectId != mainViewModel.subscriptionId) {
                mainViewModel.subscriptionIdChanged(selectId)
            }
        }

        override fun onTabUnselected(tab: TabLayout.Tab?) {
        }

        override fun onTabReselected(tab: TabLayout.Tab?) {
        }
    }
    private var mItemTouchHelper: ItemTouchHelper? = null
    val mainViewModel: MainViewModel by viewModels()

    companion object {
        private const val TAG = "MainActivity"
        private const val EXTRA_PROXY_DATA = "proxy_data"
        private const val ACTION_AUTO_CONNECT       = "com.v2ray.ang.AUTO_CONNECT_PROXY"
        private const val ACTION_STOP_CONNECTION    = "com.v2ray.ang.DISCONNECT"
        private const val ACTION_ADD_APP    = "com.v2ray.ang.ADD_APP"
        private const val ACTION_REMOVE_APP    = "com.v2ray.ang.REMOVE_APP"
    }
    // register activity result for requesting permission
    private val requestPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { isGranted: Boolean ->
            if (isGranted) {
                when (pendingAction) {
                    Action.IMPORT_QR_CODE_CONFIG ->
                        scanQRCodeForConfig.launch(Intent(this, ScannerActivity::class.java))

                    Action.READ_CONTENT_FROM_URI ->
                        chooseFileForCustomConfig.launch(Intent.createChooser(Intent(Intent.ACTION_GET_CONTENT).apply {
                            type = "*/*"
                            addCategory(Intent.CATEGORY_OPENABLE)
                        }, getString(R.string.title_file_chooser)))

                    Action.POST_NOTIFICATIONS -> {}
                    else -> {}
                }
            } else {
                toast(R.string.toast_permission_denied)
            }
            pendingAction = Action.NONE
        }

    private var pendingAction: Action = Action.NONE

    enum class Action {
        NONE,
        IMPORT_QR_CODE_CONFIG,
        READ_CONTENT_FROM_URI,
        POST_NOTIFICATIONS
    }

    private val chooseFileForCustomConfig = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val uri = it.data?.data
        if (it.resultCode == RESULT_OK && uri != null) {
            readContentFromUri(uri)
        }
    }

    private val scanQRCodeForConfig = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) {
            importBatchConfig(it.data?.getStringExtra("SCAN_RESULT"))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        title = getString(R.string.title_server)
        setSupportActionBar(binding.toolbar)

        binding.fab.setOnClickListener {
            if (mainViewModel.isRunning.value == true) {
                toast("VPN is running. STOP SERVICE NOW")
                V2RayServiceManager.stopVService(this)
            } else if ((MmkvManager.decodeSettingsString(AppConfig.PREF_MODE) ?: VPN) == VPN) {
                toast("VPN is not running. START SERVICE NOW")
                val intent = VpnService.prepare(this)
                if (intent == null) {
                    toast("startV2Ray")
                    startV2Ray()
                } else {
                    toast("VPN permission not granted")
                    requestVpnPermission.launch(intent)
                }
            } else {
                toast("VPN is not running. START SERVICE NOW")
                startV2Ray()
            }
        }
        binding.layoutTest.setOnClickListener {
            if (mainViewModel.isRunning.value == true) {
                setTestState(getString(R.string.connection_test_testing))
                mainViewModel.testCurrentServerRealPing()
            } else {
//                tv_test_state.text = getString(R.string.connection_test_fail)
            }
        }

        binding.recyclerView.setHasFixedSize(true)
        if (MmkvManager.decodeSettingsBool(AppConfig.PREF_DOUBLE_COLUMN_DISPLAY, false)) {
            binding.recyclerView.layoutManager = GridLayoutManager(this, 2)
        } else {
            binding.recyclerView.layoutManager = GridLayoutManager(this, 1)
        }
        addCustomDividerToRecyclerView(binding.recyclerView, this, R.drawable.custom_divider)
        binding.recyclerView.adapter = adapter

        mItemTouchHelper = ItemTouchHelper(SimpleItemTouchHelperCallback(adapter))
        mItemTouchHelper?.attachToRecyclerView(binding.recyclerView)

        val toggle = ActionBarDrawerToggle(
            this, binding.drawerLayout, binding.toolbar, R.string.navigation_drawer_open, R.string.navigation_drawer_close
        )
        binding.drawerLayout.addDrawerListener(toggle)
        toggle.syncState()
        binding.navView.setNavigationItemSelectedListener(this)

        initGroupTab()
        setupViewModel()
        migrateLegacy()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                pendingAction = Action.POST_NOTIFICATIONS
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (binding.drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    binding.drawerLayout.closeDrawer(GravityCompat.START)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })


        // NEW: Handle auto proxy connection intent
        handleAutoProxyIntent(intent)
    }


    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAutoProxyIntent(intent)
    }

    /**
     * NEW: Handle automatic proxy connection from external apps
     */
    private fun handleAutoProxyIntent(intent: Intent) {

        when (intent.action) {
            ACTION_AUTO_CONNECT -> {
                val proxyData = intent.getStringExtra(EXTRA_PROXY_DATA)
                if (!proxyData.isNullOrEmpty()) {
                    Log.d(AppConfig.TAG, "Received auto connect intent with proxy data: $proxyData")
                    handleAutoConnect(proxyData)
                } else {
                    Log.w(AppConfig.TAG, "Auto connect intent received but proxy data is empty")
                    toastError("No proxy data provided")
                }
            }
            ACTION_STOP_CONNECTION -> { // NEW
                Log.d(AppConfig.TAG, "Received stop connection intent")
                stopVpnConnection()
            }

            ACTION_ADD_APP -> {
                val packageName = intent.getStringExtra(EXTRA_PROXY_DATA)
                Log.d(AppConfig.TAG, "Received add app intent with package: $packageName")
                addApp(packageName)
            }

            ACTION_REMOVE_APP -> {
                val packageName = intent.getStringExtra(EXTRA_PROXY_DATA)
                Log.d(AppConfig.TAG, "Received remove app intent with package: $packageName")
                removeApp(packageName)
            }
        }
    }

    private fun addApp(packageName: String?) {
        if (packageName.isNullOrBlank()) return

        val existingApps = MmkvManager.decodeSettingsStringSet(AppConfig.PREF_PER_APP_PROXY_SET).orEmpty()

        if (!existingApps.contains(packageName)) {
            val updatedApps = existingApps.toMutableSet().apply { add(packageName) }

            MmkvManager.encodeSettings(AppConfig.PREF_PER_APP_PROXY_SET, updatedApps)
            MmkvManager.encodeSettings(AppConfig.PREF_PER_APP_PROXY, true)

            Log.i(AppConfig.TAG, "addApp: Added $packageName and enabled per-app proxy")
        }
    }

    private fun removeApp(packageName: String?) {
        if (packageName.isNullOrBlank()) return
        val existingApps = MmkvManager.decodeSettingsStringSet(AppConfig.PREF_PER_APP_PROXY_SET).orEmpty()
        if (existingApps.contains(packageName)) {
            val updatedApps = existingApps.toMutableSet().apply { remove(packageName) }
            MmkvManager.encodeSettings(AppConfig.PREF_PER_APP_PROXY_SET, updatedApps)

            if (updatedApps.isEmpty()) {
                MmkvManager.encodeSettings(AppConfig.PREF_PER_APP_PROXY, false)
            }
            Log.i(AppConfig.TAG, "removeApp: Removed $packageName and disabled per-app proxy")
        }
    }

    private fun stopVpnConnection() {
        lifecycleScope.launch(Dispatchers.Main) {
            try {
                Log.d(AppConfig.TAG, "Stopping VPN connection...")

                // Check if VPN is currently running
                if (mainViewModel.isRunning.value == true) {
                    // Stop the V2Ray service
                    V2RayServiceManager.stopVService(this@MainActivity)

                    // Wait a moment for the service to stop
                    delay(500)

                    Log.d(AppConfig.TAG, "VPN connection stopped successfully")
                    toast("VPN connection stopped")
                } else {
                    Log.d(AppConfig.TAG, "VPN is not currently running")
                    toast("VPN is not running")
                }
            } catch (e: Exception) {
                Log.e(AppConfig.TAG, "Error stopping VPN connection", e)
                toastError("Failed to stop VPN: ${e.message}")
            }
        }
    }

    private fun handleAutoConnect(proxyData: String) {
        Log.i(TAG, "Auto-connect: Received proxy data: $proxyData")

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val config = parseProxyData(proxyData)
                if (config != null) {
                    Log.i(TAG, "Auto-connect: Parsed config successfully: ${config.remarks}")

                    val existingGuid = findExistingConfig(config.server, config.serverPort, config.username, config.password, config.configType)
                    val guid = if (existingGuid != null) {
                        Log.i(TAG, "Auto-connect: Using existing config: $existingGuid")
                        existingGuid
                    } else {
                        val newGuid = UUID.randomUUID().toString()
                        MmkvManager.encodeServerConfig(newGuid, config)
                        Log.i(TAG, "Auto-connect: Created new config: $newGuid")
                        newGuid
                    }

                    launch(Dispatchers.Main) {
                        MmkvManager.setSelectServer(guid)
                        mainViewModel.reloadServerList()

                        if (mainViewModel.isRunning.value != true) {
                            if ((MmkvManager.decodeSettingsString(AppConfig.PREF_MODE) ?: VPN) == VPN) {
                                val vpnIntent = VpnService.prepare(this@MainActivity)
                                if (vpnIntent == null) {
                                    startV2Ray()
                                } else {
                                    requestVpnPermission.launch(vpnIntent)
                                }
                            } else {
                                startV2Ray()
                            }
                        }
                        toast("Auto-connected to ${config.remarks}")
                    }
                } else {
                    Log.e(TAG, "Auto-connect: Failed to parse proxy data")
                    launch(Dispatchers.Main) {
                        toast("Invalid proxy data format")
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Auto-connect: Exception occurred", e)
                launch(Dispatchers.Main) {
                    toast("Failed to auto-connect: ${e.message}")
                }
            }
        }
    }

    private fun parseProxyData(proxyData: String): ProfileItem? {
        return try {
            val normalized = when {
                "://" in proxyData -> proxyData
                else -> {
                    // Parse the format: host:port:username:password
                    val parts = proxyData.split(":")
                    if (parts.size >= 4) {
                        val host = parts[0]
                        val port = parts[1]
                        val username = parts[2]
                        val password = parts.drop(3).joinToString(":")
                        "http://$username:$password@$host:$port"
                    } else {
                        "http://$proxyData"
                    }
                }
            }

            val uri = normalized.toUri()
            val scheme = uri.scheme?.lowercase() ?: "http"
            val host = uri.host
            val port = uri.port
            val userInfo = uri.userInfo


            Log.d(TAG, "--> parseProxyData scheme :: $scheme")
            Log.d(TAG, "--> parseProxyData host :: $host | port :: $port")

            if (host == null || port == -1) {
                Log.e(TAG, "Invalid proxy format: missing host or port")
                return null
            }

            // Extract username and password if present
            val (username, password) = if (userInfo != null && ":" in userInfo) {
                val parts = userInfo.split(":", limit = 2)
                parts[0] to parts[1]
            } else {
                "" to ""
            }
            Log.d(TAG, "--> parseProxyData username :: $username | password : $password")

            // Create config based on scheme
            val config = when (scheme) {
                "http" -> createHttpConfig(host, port, username, password)
                "https" -> createHttpsConfig(host, port, username, password)
                "socks5", "socks" -> createSocksConfig(host, port, username, password)
                "vmess" -> parseVmessConfig(proxyData)
                "vless" -> parseVlessConfig(proxyData)
                "trojan" -> parseTrojanConfig(proxyData)
                "ss" -> parseShadowsocksConfig(proxyData)
                else -> {
                    // Default to HTTP proxy
                    createHttpConfig(host, port, username, password)
                }
            }

            config

        } catch (e: Exception) {
            Log.e(TAG, "Error parsing proxy data: $proxyData", e)
            null
        }
    }

    private fun createHttpConfig(host: String, port: Int, username: String, password: String): ProfileItem {
        val config = ProfileItem.create(EConfigType.HTTP)
        config.remarks = "Auto-HTTP-${host}:${if (port > 0) port else 8080}"
        config.server = host
        config.serverPort = if (port > 0) port.toString() else "8080"
        config.username = username
        config.password = password
        config.subscriptionId = "auto_connect"
        return config
    }

    private fun createHttpsConfig(host: String, port: Int, username: String, password: String): ProfileItem {
        val config = createHttpConfig(host, port, username, password)
        config.remarks = "Auto-HTTPS-${host}:${if (port > 0) port else 443}"
        config.serverPort = if (port > 0) port.toString() else "443"
        config.security = "tls"
        return config
    }

    private fun createSocksConfig(host: String, port: Int, username: String, password: String): ProfileItem {
        val config = ProfileItem.create(EConfigType.SOCKS)
        config.remarks = "Auto-SOCKS-${host}:${if (port > 0) port else 1080}"
        config.server = host
        config.serverPort = if (port > 0) port.toString() else "1080"
        config.username = username
        config.password = password
        config.subscriptionId = "auto_connect"
        return config
    }
    // Add parsing methods for other protocols
    private fun parseVmessConfig(proxyData: String): ProfileItem? {
        // Implement VMess parsing if needed
        return null
    }

    private fun parseVlessConfig(proxyData: String): ProfileItem? {
        // Implement VLESS parsing if needed
        return null
    }

    private fun parseTrojanConfig(proxyData: String): ProfileItem? {
        // Implement Trojan parsing if needed
        return null
    }

    private fun parseShadowsocksConfig(proxyData: String): ProfileItem? {
        // Implement Shadowsocks parsing if needed
        return null
    }

    private suspend fun findExistingConfig(server: String?, port: String?, username: String?, password: String?, configType: EConfigType): String? {
        return withContext(Dispatchers.IO) {
            try {
                // Get all server configs
                val serverList = MmkvManager.decodeServerList()

                // Find server with matching host, port and config type
                for (guid in serverList) {
                    val config = MmkvManager.decodeServerConfig(guid)
                    if (config != null &&
                        config.server == server &&
                        config.serverPort == port &&
                        config.username == username &&
                        config.password == password &&
                        config.configType == configType) {
                        Log.d(TAG, "Found existing server with GUID: $guid")
                        return@withContext guid
                    }
                }
                return@withContext null
            } catch (e: Exception) {
                Log.e(TAG, "Error checking for existing server", e)
                return@withContext null
            }
        }
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun setupViewModel() {
        mainViewModel.updateListAction.observe(this) { index ->
            if (index >= 0) {
                adapter.notifyItemChanged(index)
            } else {
                adapter.notifyDataSetChanged()
            }
        }
        mainViewModel.updateTestResultAction.observe(this) { setTestState(it) }
        mainViewModel.isRunning.observe(this) { isRunning ->
            adapter.isRunning = isRunning
            if (isRunning) {
                binding.fab.setImageResource(R.drawable.ic_stop_24dp)
                binding.fab.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.color_fab_active))
                setTestState(getString(R.string.connection_connected))
                binding.layoutTest.isFocusable = true
            } else {
                binding.fab.setImageResource(R.drawable.ic_play_24dp)
                binding.fab.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.color_fab_inactive))
                setTestState(getString(R.string.connection_not_connected))
                binding.layoutTest.isFocusable = false
            }
        }
        mainViewModel.startListenBroadcast()
        mainViewModel.initAssets(assets)
    }

    private fun migrateLegacy() {
        lifecycleScope.launch(Dispatchers.IO) {
            val result = MigrateManager.migrateServerConfig2Profile()
            launch(Dispatchers.Main) {
                if (result) {
                    toast(getString(R.string.migration_success))
                    mainViewModel.reloadServerList()
                } else {
                    //toast(getString(R.string.migration_fail))
                }
            }

        }
    }

    private fun initGroupTab() {
        binding.tabGroup.removeOnTabSelectedListener(tabGroupListener)
        binding.tabGroup.removeAllTabs()
        binding.tabGroup.isVisible = false

        val (listId, listRemarks) = mainViewModel.getSubscriptions(this)
        if (listId == null || listRemarks == null) {
            return
        }

        for (it in listRemarks.indices) {
            val tab = binding.tabGroup.newTab()
            tab.text = listRemarks[it]
            tab.tag = listId[it]
            binding.tabGroup.addTab(tab)
        }
        val selectIndex =
            listId.indexOf(mainViewModel.subscriptionId).takeIf { it >= 0 } ?: (listId.count() - 1)
        binding.tabGroup.selectTab(binding.tabGroup.getTabAt(selectIndex))
        binding.tabGroup.addOnTabSelectedListener(tabGroupListener)
        binding.tabGroup.isVisible = true
    }

    private fun startV2Ray() {
        if (MmkvManager.getSelectServer().isNullOrEmpty()) {
            toast(R.string.title_file_chooser)
            return
        }
        V2RayServiceManager.startVService(this)
    }

    private fun restartV2Ray() {
        if (mainViewModel.isRunning.value == true) {
            V2RayServiceManager.stopVService(this)
        }
        lifecycleScope.launch {
            delay(500)
            startV2Ray()
        }
    }

    public override fun onResume() {
        super.onResume()
        mainViewModel.reloadServerList()

        lifecycleScope.launch {
            initializeDefaultPerAppProxy(this@MainActivity)
        }
    }

    public override fun onPause() {
        super.onPause()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_main, menu)

        val searchItem = menu.findItem(R.id.search_view)
        if (searchItem != null) {
            val searchView = searchItem.actionView as SearchView
            searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
                override fun onQueryTextSubmit(query: String?): Boolean = false

                override fun onQueryTextChange(newText: String?): Boolean {
                    mainViewModel.filterConfig(newText.orEmpty())
                    return false
                }
            })

            searchView.setOnCloseListener {
                mainViewModel.filterConfig("")
                false
            }
        }
        return super.onCreateOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem) = when (item.itemId) {
        R.id.import_qrcode -> {
            importQRcode()
            true
        }

        R.id.import_clipboard -> {
            importClipboard()
            true
        }

        R.id.import_local -> {
            importConfigLocal()
            true
        }

        R.id.import_manually_vmess -> {
            importManually(EConfigType.VMESS.value)
            true
        }

        R.id.import_manually_vless -> {
            importManually(EConfigType.VLESS.value)
            true
        }

        R.id.import_manually_ss -> {
            importManually(EConfigType.SHADOWSOCKS.value)
            true
        }

        R.id.import_manually_socks -> {
            importManually(EConfigType.SOCKS.value)
            true
        }

        R.id.import_manually_http -> {
            importManually(EConfigType.HTTP.value)
            true
        }

        R.id.import_manually_trojan -> {
            importManually(EConfigType.TROJAN.value)
            true
        }

        R.id.import_manually_wireguard -> {
            importManually(EConfigType.WIREGUARD.value)
            true
        }

        R.id.import_manually_hysteria2 -> {
            importManually(EConfigType.HYSTERIA2.value)
            true
        }

        R.id.export_all -> {
            exportAll()
            true
        }

        R.id.ping_all -> {
            toast(getString(R.string.connection_test_testing_count, mainViewModel.serversCache.count()))
            mainViewModel.testAllTcping()
            true
        }

        R.id.real_ping_all -> {
            toast(getString(R.string.connection_test_testing_count, mainViewModel.serversCache.count()))
            mainViewModel.testAllRealPing()
            true
        }

        R.id.intelligent_selection_all -> {
            if (MmkvManager.decodeSettingsString(AppConfig.PREF_OUTBOUND_DOMAIN_RESOLVE_METHOD, "1") != "0") {
                toast(getString(R.string.pre_resolving_domain))
            }
            mainViewModel.createIntelligentSelectionAll()
            true
        }

        R.id.service_restart -> {
            restartV2Ray()
            true
        }

        R.id.del_all_config -> {
            delAllConfig()
            true
        }

        R.id.del_duplicate_config -> {
            delDuplicateConfig()
            true
        }

        R.id.del_invalid_config -> {
            delInvalidConfig()
            true
        }

        R.id.sort_by_test_results -> {
            sortByTestResults()
            true
        }

        R.id.sub_update -> {
            importConfigViaSub()
            true
        }


        else -> super.onOptionsItemSelected(item)
    }

    private fun importManually(createConfigType: Int) {
        startActivity(
            Intent()
                .putExtra("createConfigType", createConfigType)
                .putExtra("subscriptionId", mainViewModel.subscriptionId)
                .setClass(this, ServerActivity::class.java)
        )
    }

    /**
     * import config from qrcode
     */
    private fun importQRcode(): Boolean {
        val permission = Manifest.permission.CAMERA
        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            scanQRCodeForConfig.launch(Intent(this, ScannerActivity::class.java))
        } else {
            pendingAction = Action.IMPORT_QR_CODE_CONFIG
            requestPermissionLauncher.launch(permission)
        }
        return true
    }

    /**
     * import config from clipboard
     */
    private fun importClipboard()
            : Boolean {
        try {
            val clipboard = Utils.getClipboard(this)
            importBatchConfig(clipboard)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import config from clipboard", e)
            return false
        }
        return true
    }

    private fun importBatchConfig(server: String?) {
        binding.pbWaiting.show()

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val (count, countSub) = AngConfigManager.importBatchConfig(server, mainViewModel.subscriptionId, true)
                delay(500L)
                withContext(Dispatchers.Main) {
                    when {
                        count > 0 -> {
                            toast(getString(R.string.title_import_config_count, count))
                            mainViewModel.reloadServerList()
                        }

                        countSub > 0 -> initGroupTab()
                        else -> toastError(R.string.toast_failure)
                    }
                    binding.pbWaiting.hide()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    toastError(R.string.toast_failure)
                    binding.pbWaiting.hide()
                }
                Log.e(TAG, "Failed to import batch config", e)
            }
        }
    }

    /**
     * import config from local config file
     */
    private fun importConfigLocal(): Boolean {
        try {
            showFileChooser()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to import config from local file", e)
            return false
        }
        return true
    }


    /**
     * import config from sub
     */
    private fun importConfigViaSub(): Boolean {
        binding.pbWaiting.show()

        lifecycleScope.launch(Dispatchers.IO) {
            val count = mainViewModel.updateConfigViaSubAll()
            delay(500L)
            launch(Dispatchers.Main) {
                if (count > 0) {
                    toast(getString(R.string.title_update_config_count, count))
                    mainViewModel.reloadServerList()
                } else {
                    toastError(R.string.toast_failure)
                }
                binding.pbWaiting.hide()
            }
        }
        return true
    }

    private fun exportAll() {
        binding.pbWaiting.show()
        lifecycleScope.launch(Dispatchers.IO) {
            val ret = mainViewModel.exportAllServer()
            launch(Dispatchers.Main) {
                if (ret > 0)
                    toast(getString(R.string.title_export_config_count, ret))
                else
                    toastError(R.string.toast_failure)
                binding.pbWaiting.hide()
            }
        }
    }

    private fun delAllConfig() {
        AlertDialog.Builder(this).setMessage(R.string.del_config_comfirm)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                binding.pbWaiting.show()
                lifecycleScope.launch(Dispatchers.IO) {
                    val ret = mainViewModel.removeAllServer()
                    launch(Dispatchers.Main) {
                        mainViewModel.reloadServerList()
                        toast(getString(R.string.title_del_config_count, ret))
                        binding.pbWaiting.hide()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                //do noting
            }
            .show()
    }

    private fun delDuplicateConfig() {
        AlertDialog.Builder(this).setMessage(R.string.del_config_comfirm)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                binding.pbWaiting.show()
                lifecycleScope.launch(Dispatchers.IO) {
                    val ret = mainViewModel.removeDuplicateServer()
                    launch(Dispatchers.Main) {
                        mainViewModel.reloadServerList()
                        toast(getString(R.string.title_del_duplicate_config_count, ret))
                        binding.pbWaiting.hide()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                //do noting
            }
            .show()
    }

    private fun delInvalidConfig() {
        AlertDialog.Builder(this).setMessage(R.string.del_invalid_config_comfirm)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                binding.pbWaiting.show()
                lifecycleScope.launch(Dispatchers.IO) {
                    val ret = mainViewModel.removeInvalidServer()
                    launch(Dispatchers.Main) {
                        mainViewModel.reloadServerList()
                        toast(getString(R.string.title_del_config_count, ret))
                        binding.pbWaiting.hide()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                //do noting
            }
            .show()
    }

    private fun sortByTestResults() {
        binding.pbWaiting.show()
        lifecycleScope.launch(Dispatchers.IO) {
            mainViewModel.sortByTestResults()
            launch(Dispatchers.Main) {
                mainViewModel.reloadServerList()
                binding.pbWaiting.hide()
            }
        }
    }

    /**
     * show file chooser
     */
    private fun showFileChooser() {
        val intent = Intent(Intent.ACTION_GET_CONTENT)
        intent.type = "*/*"
        intent.addCategory(Intent.CATEGORY_OPENABLE)

        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            pendingAction = Action.READ_CONTENT_FROM_URI
            chooseFileForCustomConfig.launch(Intent.createChooser(intent, getString(R.string.title_file_chooser)))
        } else {
            requestPermissionLauncher.launch(permission)
        }
    }

    /**
     * read content from uri
     */
    private fun readContentFromUri(uri: Uri) {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

        if (ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED) {
            try {
                contentResolver.openInputStream(uri).use { input ->
                    importBatchConfig(input?.bufferedReader()?.readText())
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read content from URI", e)
            }
        } else {
            requestPermissionLauncher.launch(permission)
        }
    }

    private fun setTestState(content: String?) {
        binding.tvTestState.text = content
    }

//    val mConnection = object : ServiceConnection {
//        override fun onServiceDisconnected(name: ComponentName?) {
//        }
//
//        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
//            sendMsg(AppConfig.MSG_REGISTER_CLIENT, "")
//        }
//    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_BUTTON_B) {
            moveTaskToBack(false)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }


    override fun onNavigationItemSelected(item: MenuItem): Boolean {
        // Handle navigation view item clicks here.
        when (item.itemId) {
            R.id.sub_setting -> requestSubSettingActivity.launch(Intent(this, SubSettingActivity::class.java))
            R.id.per_app_proxy_settings -> startActivity(Intent(this, PerAppProxyActivity::class.java))
            R.id.routing_setting -> requestSubSettingActivity.launch(Intent(this, RoutingSettingActivity::class.java))
            R.id.user_asset_setting -> startActivity(Intent(this, UserAssetActivity::class.java))
            R.id.settings -> startActivity(
                Intent(this, SettingsActivity::class.java)
                    .putExtra("isRunning", mainViewModel.isRunning.value == true)
            )

            R.id.promotion -> Utils.openUri(this, "${Utils.decode(AppConfig.APP_PROMOTION_URL)}?t=${System.currentTimeMillis()}")
            R.id.logcat -> startActivity(Intent(this, LogcatActivity::class.java))
            R.id.check_for_update -> startActivity(Intent(this, CheckUpdateActivity::class.java))
            R.id.about -> startActivity(Intent(this, AboutActivity::class.java))
        }

        binding.drawerLayout.closeDrawer(GravityCompat.START)
        return true
    }
}