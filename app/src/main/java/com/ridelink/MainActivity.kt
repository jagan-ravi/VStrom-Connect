package com.ridelink

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.ridelink.ble.CompanionHelper
import com.ridelink.cloud.FirebaseSyncManager
import com.ridelink.ui.DashboardScreen
import com.ridelink.ui.ServiceScreen
import com.ridelink.ui.SettingsScreen
import com.ridelink.ui.TripsHubScreen
import com.ridelink.ui.theme.RideLinkTheme

private data class NavTab(val label: String, val iconRes: Int)

class MainActivity : ComponentActivity() {

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        FirebaseSyncManager.get(this)
        CompanionHelper.syncObservation(this)
        if (BuildConfig.DEBUG) DemoData.seedIfEmpty(this)
        permissions.launch(
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.READ_CONTACTS,
            )
        )
        val tabs = listOf(
            NavTab("Dashboard", R.drawable.ic_nav_dashboard),
            NavTab("Trips", R.drawable.ic_nav_trips),
            NavTab("Service", R.drawable.ic_nav_service),
            NavTab("Settings", R.drawable.ic_nav_settings),
        )
        setContent {
            RideLinkTheme {
                var tab by rememberSaveable { mutableIntStateOf(0) }
                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            tabs.forEachIndexed { i, navTab ->
                                NavigationBarItem(
                                    selected = tab == i,
                                    onClick = { tab = i },
                                    icon = { Icon(painterResource(navTab.iconRes), contentDescription = navTab.label) },
                                    label = { Text(navTab.label) },
                                )
                            }
                        }
                    },
                ) { pad ->
                    val m = Modifier.padding(bottom = pad.calculateBottomPadding())
                    when (tab) {
                        0 -> DashboardScreen(m, onOpenService = { tab = 2 })
                        1 -> TripsHubScreen(m)
                        2 -> ServiceScreen(m)
                        else -> SettingsScreen(m)
                    }
                }
            }
        }
    }
}
