package com.devshree.ai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var etApiKey: EditText
    private lateinit var btnSaveKey: Button
    private lateinit var rgLanguage: RadioGroup
    private lateinit var rbHindi: RadioButton
    private lateinit var rbEnglish: RadioButton
    private lateinit var btnStartService: Button
    private lateinit var btnStopService: Button
    private lateinit var tvStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etApiKey = findViewById(R.id.etApiKey)
        btnSaveKey = findViewById(R.id.btnSaveKey)
        rgLanguage = findViewById(R.id.rgLanguage)
        rbHindi = findViewById(R.id.rbHindi)
        rbEnglish = findViewById(R.id.rbEnglish)
        btnStartService = findViewById(R.id.btnStartService)
        btnStopService = findViewById(R.id.btnStopService)
        tvStatus = findViewById(R.id.tvStatus)

        val prefs = getSharedPreferences("DevshreePrefs", Context.MODE_PRIVATE)
        etApiKey.setText(prefs.getString("gemini_api_key", ""))

        val savedLang = prefs.getString("language_mode", "HI")
        if (savedLang == "EN") {
            rbEnglish.isChecked = true
        } else {
            rbHindi.isChecked = true
        }

        rgLanguage.setOnCheckedChangeListener { _, checkedId ->
            val lang = if (checkedId == R.id.rbEnglish) "EN" else "HI"
            prefs.edit().putString("language_mode", lang).apply()
        }

        btnSaveKey.setOnClickListener {
            val key = etApiKey.text.toString().trim()
            if (key.isEmpty()) {
                Toast.makeText(this, "Kripya pehle API Key daalein!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs.edit().putString("gemini_api_key", key).apply()
            Toast.makeText(this, "API Key Saved!", Toast.LENGTH_SHORT).show()
        }

        btnStartService.setOnClickListener {
            val key = etApiKey.text.toString().trim()
            if (key.isEmpty()) {
                Toast.makeText(this, "Kripya pehle API Key daalein!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs.edit().putString("gemini_api_key", key).apply()

            if (checkAndRequestPermissions()) {
                startDevshreeAssistant()
            }
        }

        btnStopService.setOnClickListener {
            val stopIntent = Intent(this, DevshreeService::class.java).apply {
                action = DevshreeService.ACTION_STOP
            }
            startService(stopIntent)
            tvStatus.text = "Status: Devshree Stopped"
        }

        if (DevshreeService.isRunning) {
            tvStatus.text = "Status: Listening for 'Hey Devshree'..."
        }
    }

    private fun checkAndRequestPermissions(): Boolean {
        val requiredPermissions = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.SEND_SMS,
            Manifest.permission.RECEIVE_SMS,
            Manifest.permission.READ_SMS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requiredPermissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }

        val missing = requiredPermissions.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }

        return if (missing.isEmpty()) {
            true
        } else {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 1001)
            false
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1001) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED
            ) {
                startDevshreeAssistant()
            } else {
                Toast.makeText(this, "Microphone permission is required for 'Hey Devshree'!", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun startDevshreeAssistant() {
        val intent = Intent(this, DevshreeService::class.java).apply {
            action = DevshreeService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
        tvStatus.text = "Status: Listening for 'Hey Devshree'..."
        Toast.makeText(this, "Devshree is now listening!", Toast.LENGTH_SHORT).show()
    }
}
