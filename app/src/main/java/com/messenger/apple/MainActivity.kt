package com.messenger.apple

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.UUID

class MainActivity : AppCompatActivity() {

    companion object {
        private val APP_UUID: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
        private const val APP_NAME = "AppleGramBT"
    }

    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText

    private var adapter: BluetoothAdapter? = null
    private var serverSocket: BluetoothServerSocket? = null
    private var socket: BluetoothSocket? = null
    private var readerThread: Thread? = null

    private val requestPermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        logView = findViewById(R.id.logView)
        scroll = findViewById(R.id.scroll)
        input = findViewById(R.id.messageInput)

        findViewById<Button>(R.id.buttonServer).setOnClickListener { startServer() }
        findViewById<Button>(R.id.buttonClient).setOnClickListener { startClient() }
        findViewById<Button>(R.id.buttonSend).setOnClickListener { sendMessage() }
        findViewById<Button>(R.id.buttonScan).setOnClickListener { startDiscovery() }

        adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager).adapter
        requestBtPermissions()
        registerDiscovery()
    }

    private fun requestBtPermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms += Manifest.permission.BLUETOOTH_CONNECT
            perms += Manifest.permission.BLUETOOTH_SCAN
            perms += Manifest.permission.BLUETOOTH_ADVERTISE
        } else {
            perms += Manifest.permission.ACCESS_FINE_LOCATION
        }
        val missing = perms.filter {
            ActivityCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) requestPermissions.launch(missing.toTypedArray())
    }

    private fun hasBtPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ActivityCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    private fun startServer() {
        if (!hasBtPermissions()) { addMessage("Нет разрешений Bluetooth"); return }
        val a = adapter ?: run { addMessage("Bluetooth не поддерживается"); return }
        if (!a.isEnabled) { addMessage("Включите Bluetooth"); return }
        addMessage("Сервер: ждём подключения…")
        Thread {
            try {
                serverSocket = a.listenUsingRfcommWithServiceRecord(APP_NAME, APP_UUID)
                val s = serverSocket?.accept()
                serverSocket?.close()
                serverSocket = null
                socket = s
                runOnUiThread { addMessage("Клиент подключился") }
                startReading()
            } catch (e: IOException) {
                runOnUiThread { addMessage("Ошибка сервера: ${e.message}") }
            }
        }.start()
    }

    private fun startClient() {
        if (!hasBtPermissions()) { addMessage("Нет разрешений Bluetooth"); return }
        val a = adapter ?: run { addMessage("Bluetooth не поддерживается"); return }
        if (!a.isEnabled) { addMessage("Включите Bluetooth"); return }

        val bonded = a.bondedDevices
        if (bonded.isNullOrEmpty()) {
            addMessage("Нет сопряжённых устройств. Сопрягите телефоны в настройках Bluetooth.")
            return
        }
        val device: BluetoothDevice = bonded.first()
        addMessage("Подключаемся к ${device.name ?: device.address}…")

        Thread {
            try {
                val s = device.createRfcommSocketToServiceRecord(APP_UUID)
                a.cancelDiscovery()
                s.connect()
                socket = s
                runOnUiThread { addMessage("Подключено") }
                startReading()
            } catch (e: IOException) {
                runOnUiThread { addMessage("Не удалось подключиться: ${e.message}") }
            }
        }.start()
    }

    private fun startDiscovery() {
        if (!hasBtPermissions()) { addMessage("Нет разрешений Bluetooth"); return }
        val a = adapter ?: return
        if (!a.isEnabled) { addMessage("Включите Bluetooth"); return }
        addMessage("Поиск устройств…")
        a.startDiscovery()
    }

    private val discoveryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_FOUND -> {
                    val d = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE)
                    if (d != null) addMessage("Найдено: ${d.name ?: "без имени"} — ${d.address}")
                }
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> addMessage("Поиск завершён")
            }
        }
    }

    private fun registerDiscovery() {
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(discoveryReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(discoveryReceiver, filter)
        }
    }

    private fun startReading() {
        readerThread?.interrupt()
        readerThread = Thread {
            try {
                val reader = BufferedReader(InputStreamReader(socket?.inputStream))
                while (true) {
                    val line = reader.readLine() ?: break
                    runOnUiThread { addMessage("← $line") }
                }
            } catch (e: Exception) {
                runOnUiThread { addMessage("Соединение закрыто: ${e.message}") }
            }
        }.also { it.start() }
    }

    private fun sendMessage() {
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        val s = socket
        if (s == null) { addMessage("Нет соединения"); return }

        Thread {
            try {
                s.outputStream.write((text + "\n").toByteArray())
                s.outputStream.flush()
                runOnUiThread {
                    addMessage("→ $text")
                    input.setText("")
                }
            } catch (e: IOException) {
                runOnUiThread { addMessage("Ошибка отправки: ${e.message}") }
            }
        }.start()
    }

    private fun addMessage(text: String) {
        logView.append(if (logView.text.isEmpty()) text else "\n$text")
        scroll.post { scroll.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    override fun onDestroy() {
        try { unregisterReceiver(discoveryReceiver) } catch (_: Exception) { }
        try { socket?.close() } catch (_: Exception) { }
        try { serverSocket?.close() } catch (_: Exception) { }
        super.onDestroy()
    }
}
