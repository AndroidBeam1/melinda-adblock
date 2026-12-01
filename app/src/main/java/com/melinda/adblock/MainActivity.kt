package com.melinda.adblock

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.melinda.adblock.databinding.ActivityMainBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var updatingSwitch = false
    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() {
            refreshUi()
            handler.postDelayed(this, 1000)
        }
    }

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            startService()
        } else {
            Toast.makeText(this, "VPN permission is needed for ad blocking to work.", Toast.LENGTH_LONG).show()
            binding.toggleSwitch.isChecked = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        AdBlockStore.loadCounters(this)

        binding.blocklistInfo.text =
            "Blocklist: ${Blocklist.size(this)} ad/tracker domains, built in. Works offline."

        binding.toggleSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (updatingSwitch) return@setOnCheckedChangeListener
            if (isChecked) {
                requestVpnPermission()
            } else {
                stopService()
            }
            refreshUi()
        }

        binding.pauseButton.setOnClickListener {
            AdBlockStore.setPauseUntil(this, System.currentTimeMillis() + 10 * 60 * 1000)
            Toast.makeText(this, "Paused for 10 minutes. Blocking turns back on by itself.", Toast.LENGTH_LONG).show()
            refreshUi()
        }

        binding.whitelistAddButton.setOnClickListener {
            val domain = binding.whitelistEdit.text.toString().trim().lowercase()
            if (domain.isEmpty()) {
                Toast.makeText(this, "Type a domain first, e.g. example.com", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AdBlockStore.addWhitelist(this, domain)
            binding.whitelistEdit.text?.clear()
            Toast.makeText(this, "$domain will never be blocked.", Toast.LENGTH_SHORT).show()
            refreshUi()
        }
    }

    override fun onResume() {
        super.onResume()
        updatingSwitch = true
        binding.toggleSwitch.isChecked = AdBlockVpnService.running
        updatingSwitch = false
        handler.post(refreshRunnable)
        refreshUi()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refreshRunnable)
    }

    private fun requestVpnPermission() {
        val intent = VpnService.prepare(this)
        if (intent != null) {
            vpnPermissionLauncher.launch(intent)
        } else {
            // Permission was already granted earlier.
            startService()
        }
    }

    private fun startService() {
        val intent = Intent(this, AdBlockVpnService::class.java)
        intent.action = AdBlockVpnService.ACTION_START
        startService(intent)
    }

    private fun stopService() {
        val intent = Intent(this, AdBlockVpnService::class.java)
        intent.action = AdBlockVpnService.ACTION_STOP
        startService(intent)
    }

    private fun refreshUi() {
        val running = AdBlockVpnService.running
        updatingSwitch = true
        binding.toggleSwitch.isChecked = running
        updatingSwitch = false
        if (AdBlockStore.isPaused(this)) {
            val until = SimpleDateFormat("HH:mm", Locale.getDefault())
                .format(Date(AdBlockStore.getPauseUntil(this)))
            binding.statusText.text = "Paused until $until — blocking is off, then it turns back on."
        } else if (running) {
            binding.statusText.text = "Protected — ad blocking is ON"
        } else {
            binding.statusText.text = "Off — ads are not blocked"
        }
        binding.blockedCount.text = "Blocked: ${AdBlockStats.blocked.get()}"
        binding.allowedCount.text = "Allowed: ${AdBlockStats.allowed.get()}"
        val recent = AdBlockStats.recentBlocked.take(20)
        binding.recentList.text = if (recent.isEmpty()) {
            "No ads blocked yet. Turn it on and open an app with ads."
        } else {
            recent.joinToString("\n")
        }
        val whitelist = AdBlockStore.getWhitelist(this)
        binding.whitelistList.text = if (whitelist.isEmpty()) {
            "Whitelist: none yet."
        } else {
            "Whitelist:\n" + whitelist.sorted().joinToString("\n")
        }
    }
}
