package com.touch2key

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File

class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_PICK_SCREENSHOT = 1001
        private const val REQ_PICK_COORDS = 1002
        private const val REQ_IMPORT_SAF = 1003
        private const val REQ_EXPORT_SAF = 1004
        private const val REQ_PICK_TARGET_APP = 1005
        private const val REQ_PICK_ROOT_IMAGE = 1006
        private const val REQ_STORAGE_PERMISSION_ROOT = 2001
        private const val REQ_STORAGE_PERMISSION_EXPORT = 2002
        private const val REQ_STORAGE_PERMISSION_ROOT_IMAGE = 2003

        private const val PREF_PENDING_ROOT_ACTION = "pending_root_action"
        private const val ACTION_NONE = 0
        private const val ACTION_IMPORT_ROOT = 1
        private const val ACTION_EXPORT_ROOT = 2
        private const val ACTION_SCAN_ROOT_IMAGES = 3
    }

    private lateinit var textAccessibilityStatus: TextView
    private lateinit var textTargetApp: TextView
    private lateinit var textMappingCount: TextView
    private lateinit var textRootFiles: TextView
    private lateinit var textScreenshotName: TextView
    private lateinit var editScreenW: EditText
    private lateinit var editScreenH: EditText
    private lateinit var recyclerMappings: RecyclerView

    private lateinit var adapter: MappingAdapter
    private lateinit var config: PresetConfig

    private var screenshotUri: Uri? = null
    private var pendingRootAction: Int = ACTION_NONE

    // Used when coordinate picker returns.
    private var editingMappingIndex: Int = -1
    private var pendingCoordX: Int? = null
    private var pendingCoordY: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        config = Prefs.loadConfig(this)
        screenshotUri = Prefs.getScreenshotUri(this)?.let { Uri.parse(it) }

        bindViews()
        setupRecycler()
        refreshUi()
        scanRootFiles(showToastIfMissing = false)
    }

    override fun onResume() {
        super.onResume()
        refreshAccessibilityStatus()
        // Reload in case service or another flow changed it.
        config = Prefs.loadConfig(this)
        refreshUi()
        consumeOverlayPointIfAny()
    }

    private fun consumeOverlayPointIfAny() {
        val point = Prefs.consumeLastOverlayPoint(this) ?: return
        val (x, y) = point
        AlertDialog.Builder(this)
            .setTitle("オーバーレイ座標を受け取りました")
            .setMessage("X=$x, Y=$y\n\nこの座標で新しいマッピングを作成しますか？")
            .setPositiveButton("作成する") { _, _ ->
                openEditDialogWithInitial(null, KeyMapping(name = "オーバーレイ配置", x = x, y = y))
            }
            .setNegativeButton("閉じる", null)
            .show()
    }

    private fun bindViews() {
        textAccessibilityStatus = findViewById(R.id.textAccessibilityStatus)
        textTargetApp = findViewById(R.id.textTargetApp)
        textMappingCount = findViewById(R.id.textMappingCount)
        textRootFiles = findViewById(R.id.textRootFiles)
        textScreenshotName = findViewById(R.id.textScreenshotName)
        editScreenW = findViewById(R.id.editScreenW)
        editScreenH = findViewById(R.id.editScreenH)
        recyclerMappings = findViewById(R.id.recyclerMappings)

        findViewById<View>(R.id.btnOpenAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        findViewById<View>(R.id.btnPickTargetApp).setOnClickListener {
            startActivityForResult(Intent(this, AppPickerActivity::class.java), REQ_PICK_TARGET_APP)
        }
        findViewById<View>(R.id.btnUseN3Rally).setOnClickListener {
            config.targetPackage = "com.nae3.N3tRally"
            saveAndRefresh()
        }
        findViewById<View>(R.id.btnApplyScreenSize).setOnClickListener {
            val w = editScreenW.text.toString().toIntOrNull() ?: 1920
            val h = editScreenH.text.toString().toIntOrNull() ?: 1200
            config.screenWidth = w.coerceAtLeast(1)
            config.screenHeight = h.coerceAtLeast(1)
            saveAndRefresh()
        }
        findViewById<View>(R.id.btnAddMapping).setOnClickListener {
            openEditDialog(null)
        }
        findViewById<View>(R.id.btnImportRoot).setOnClickListener {
            ensureStoragePermissionThen(ACTION_IMPORT_ROOT) { importFromRoot() }
        }
        findViewById<View>(R.id.btnExportRoot).setOnClickListener {
            ensureStoragePermissionThen(ACTION_EXPORT_ROOT) { exportToRoot() }
        }
        findViewById<View>(R.id.btnImportSaf).setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain", "*/*"))
            }
            startActivityForResult(intent, REQ_IMPORT_SAF)
        }
        findViewById<View>(R.id.btnExportSaf).setOnClickListener {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/json"
                putExtra(Intent.EXTRA_TITLE, StorageUtil.PRESET_FILE_NAME)
            }
            startActivityForResult(intent, REQ_EXPORT_SAF)
        }
        findViewById<View>(R.id.btnPickScreenshot).setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            }
            startActivityForResult(intent, REQ_PICK_SCREENSHOT)
        }
        findViewById<View>(R.id.btnPickScreenshotFromRoot).setOnClickListener {
            ensureStoragePermissionThen(ACTION_SCAN_ROOT_IMAGES) { pickScreenshotFromRoot() }
        }
        findViewById<View>(R.id.btnOverlayEdit).setOnClickListener {
            launchOverlayEditor()
        }
    }

    private fun setupRecycler() {
        adapter = MappingAdapter(
            onToggle = { index, enabled ->
                if (index in config.mappings.indices) {
                    config.mappings[index].enabled = enabled
                    saveAndRefresh()
                }
            },
            onEdit = { index ->
                if (index in config.mappings.indices) {
                    openEditDialog(index)
                }
            }
        )
        recyclerMappings.layoutManager = LinearLayoutManager(this)
        recyclerMappings.adapter = adapter
    }

    private fun refreshUi() {
        textTargetApp.text = if (config.targetPackage.isBlank()) {
            getString(R.string.no_target_selected)
        } else {
            config.targetPackage
        }
        editScreenW.setText(config.screenWidth.toString())
        editScreenH.setText(config.screenHeight.toString())
        adapter.submit(config.mappings)
        textMappingCount.text = "${config.mappings.size} 件"
        textScreenshotName.text = screenshotUri?.toString() ?: "未選択"
        refreshAccessibilityStatus()
    }

    private fun refreshAccessibilityStatus() {
        val enabled = isAccessibilityServiceEnabled()
        textAccessibilityStatus.text = if (enabled) {
            getString(R.string.status_accessibility_on)
        } else {
            getString(R.string.status_accessibility_off)
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val expected = "$packageName/${KeyMappingAccessibilityService::class.java.name}"
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) || it.endsWith("/.KeyMappingAccessibilityService") && it.startsWith(packageName) }
    }

    private fun saveAndRefresh() {
        Prefs.saveConfig(this, config)
        refreshUi()
    }

    // -----------------------------
    // Edit dialog + Record key
    // -----------------------------

    private fun openEditDialog(mappingIndex: Int?) {
        val isNew = mappingIndex == null
        val working = if (isNew) {
            KeyMapping(name = "ボタン${config.mappings.size + 1}", x = 960, y = 600)
        } else {
            val src = config.mappings[mappingIndex!!]
            src.copy()
        }

        val view = LayoutInflater.from(this).inflate(R.layout.dialog_edit_mapping, null)
        val editName = view.findViewById<EditText>(R.id.editMappingName)
        val btnRecord = view.findViewById<Button>(R.id.btnRecordKey)
        val textRecordStatus = view.findViewById<TextView>(R.id.textRecordStatus)
        val editKeyCode = view.findViewById<EditText>(R.id.editKeyCode)
        val editScanCode = view.findViewById<EditText>(R.id.editScanCode)
        val textKeyLabel = view.findViewById<TextView>(R.id.textKeyLabel)
        val editX = view.findViewById<EditText>(R.id.editX)
        val editY = view.findViewById<EditText>(R.id.editY)
        val btnPickFromScreenshot = view.findViewById<Button>(R.id.btnPickFromScreenshot)

        fun updateKeyLabel() {
            val kc = editKeyCode.text.toString().toIntOrNull() ?: 0
            val sc = editScanCode.text.toString().toIntOrNull() ?: 0
            val label = if (kc != 0) KeyEvent.keyCodeToString(kc) else "(keyCodeなし)"
            textKeyLabel.text = "キー表示: $label / scanCode=$sc"
        }

        editName.setText(working.name)
        editKeyCode.setText(working.keyCode.toString())
        editScanCode.setText(working.scanCode.toString())
        editX.setText(working.x.toString())
        editY.setText(working.y.toString())
        updateKeyLabel()

        // +/- buttons
        fun bindNudge(btnId: Int, target: EditText, delta: Int) {
            view.findViewById<Button>(btnId).setOnClickListener {
                val v = target.text.toString().toIntOrNull() ?: 0
                target.setText((v + delta).coerceAtLeast(0).toString())
            }
        }
        bindNudge(R.id.btnXMinus10, editX, -10)
        bindNudge(R.id.btnXMinus1, editX, -1)
        bindNudge(R.id.btnXPlus1, editX, +1)
        bindNudge(R.id.btnXPlus10, editX, +10)
        bindNudge(R.id.btnYMinus10, editY, -10)
        bindNudge(R.id.btnYMinus1, editY, -1)
        bindNudge(R.id.btnYPlus1, editY, +1)
        bindNudge(R.id.btnYPlus10, editY, +10)

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { updateKeyLabel() }
        }
        editKeyCode.addTextChangedListener(watcher)
        editScanCode.addTextChangedListener(watcher)

        var recording = false

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (isNew) R.string.dialog_add_title else R.string.dialog_edit_title)
            .setView(view)
            .setPositiveButton(R.string.btn_save, null) // set later to prevent auto-dismiss
            .setNegativeButton(R.string.btn_cancel, null)
            .apply {
                if (!isNew) {
                    setNeutralButton(R.string.btn_delete, null)
                }
            }
            .create()

        dialog.setOnShowListener {
            val saveBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            saveBtn.setOnClickListener {
                val name = editName.text.toString().trim().ifEmpty { "ボタン" }
                val keyCode = editKeyCode.text.toString().toIntOrNull() ?: 0
                val scanCode = editScanCode.text.toString().toIntOrNull() ?: 0
                val x = editX.text.toString().toIntOrNull() ?: 0
                val y = editY.text.toString().toIntOrNull() ?: 0
                if (keyCode == 0 && scanCode == 0) {
                    Toast.makeText(this, "keyCode か scanCode を設定してください（Record推奨）", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                working.name = name
                working.keyCode = keyCode
                working.scanCode = scanCode
                working.x = x.coerceAtLeast(0)
                working.y = y.coerceAtLeast(0)

                if (isNew) {
                    config.mappings.add(working)
                } else {
                    val idx = mappingIndex!!
                    if (idx in config.mappings.indices) {
                        // preserve enabled unless changed elsewhere
                        working.enabled = config.mappings[idx].enabled
                        config.mappings[idx] = working
                    }
                }
                saveAndRefresh()
                dialog.dismiss()
            }

            val deleteBtn = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
            deleteBtn?.setOnClickListener {
                if (!isNew) {
                    val idx = mappingIndex!!
                    if (idx in config.mappings.indices) {
                        config.mappings.removeAt(idx)
                        saveAndRefresh()
                    }
                }
                dialog.dismiss()
            }
        }

        // Record key: capture the next physical key event at dialog level.
        dialog.setOnKeyListener { _, keyCode, event ->
            if (!recording) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) {
                // Ignore modifier-only noise? record anyway; user can re-record.
                editKeyCode.setText(keyCode.toString())
                editScanCode.setText(event.scanCode.toString())
                updateKeyLabel()
                textRecordStatus.text = "記録: ${KeyEvent.keyCodeToString(keyCode)} (keyCode=$keyCode, scanCode=${event.scanCode})"
                recording = false
                btnRecord.text = getString(R.string.btn_record_key)
                Toast.makeText(this, R.string.msg_key_recorded, Toast.LENGTH_SHORT).show()
                return@setOnKeyListener true
            }
            // Consume UP too during recording to avoid side effects.
            if (event.action == KeyEvent.ACTION_UP) return@setOnKeyListener true
            false
        }

        btnRecord.setOnClickListener {
            recording = !recording
            if (recording) {
                btnRecord.text = getString(R.string.btn_recording)
                textRecordStatus.text = getString(R.string.msg_record_prompt)
            } else {
                btnRecord.text = getString(R.string.btn_record_key)
                textRecordStatus.text = ""
            }
        }

        btnPickFromScreenshot.setOnClickListener {
            val uri = screenshotUri
            if (uri == null) {
                Toast.makeText(this, R.string.msg_select_screenshot_first, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            // Stash current dialog values into pending fields and launch picker.
            pendingCoordX = editX.text.toString().toIntOrNull() ?: 0
            pendingCoordY = editY.text.toString().toIntOrNull() ?: 0
            editingMappingIndex = mappingIndex ?: -2 // -2 means "new mapping being edited"
            // Also stash the working values so we can reopen after picker returns.
            stashDialogWorkingValues(
                mappingIndex = mappingIndex,
                name = editName.text.toString(),
                keyCode = editKeyCode.text.toString().toIntOrNull() ?: 0,
                scanCode = editScanCode.text.toString().toIntOrNull() ?: 0,
                x = pendingCoordX ?: 0,
                y = pendingCoordY ?: 0,
                enabled = if (isNew) true else config.mappings.getOrNull(mappingIndex!!)?.enabled ?: true
            )
            val intent = Intent(this, CoordinatePickerActivity::class.java).apply {
                putExtra(CoordinatePickerActivity.EXTRA_IMAGE_URI, uri.toString())
                putExtra(CoordinatePickerActivity.EXTRA_X, pendingCoordX ?: 0)
                putExtra(CoordinatePickerActivity.EXTRA_Y, pendingCoordY ?: 0)
                putExtra(CoordinatePickerActivity.EXTRA_SCREEN_W, config.screenWidth)
                putExtra(CoordinatePickerActivity.EXTRA_SCREEN_H, config.screenHeight)
            }
            dialog.dismiss()
            startActivityForResult(intent, REQ_PICK_COORDS)
        }

        dialog.show()
    }

    // Temporary stash for reopening edit dialog after coordinate picker returns.
    private var stashedEditMapping: KeyMapping? = null
    private var stashedEditIndex: Int? = null // null = none, -1 = new, >=0 = existing index

    private fun stashDialogWorkingValues(
        mappingIndex: Int?,
        name: String,
        keyCode: Int,
        scanCode: Int,
        x: Int,
        y: Int,
        enabled: Boolean
    ) {
        stashedEditIndex = mappingIndex ?: -1
        stashedEditMapping = KeyMapping(
            id = if (mappingIndex != null) config.mappings.getOrNull(mappingIndex)?.id ?: java.util.UUID.randomUUID().toString() else java.util.UUID.randomUUID().toString(),
            name = name,
            keyCode = keyCode,
            scanCode = scanCode,
            x = x,
            y = y,
            enabled = enabled
        )
    }

    private fun reopenStashedEditDialog() {
        val stashed = stashedEditMapping ?: return
        val idx = stashedEditIndex ?: return
        stashedEditMapping = null
        stashedEditIndex = null

        if (idx >= 0) {
            // Existing mapping: update the in-memory copy temporarily? Better just open with stashed values.
            // We'll open dialog using a synthetic index approach by injecting values.
            openEditDialogWithInitial(idx, stashed)
        } else {
            // New mapping
            openEditDialogWithInitial(null, stashed)
        }
    }

    private fun openEditDialogWithInitial(mappingIndex: Int?, initial: KeyMapping) {
        val isNew = mappingIndex == null
        val working = initial.copy()

        val view = LayoutInflater.from(this).inflate(R.layout.dialog_edit_mapping, null)
        val editName = view.findViewById<EditText>(R.id.editMappingName)
        val btnRecord = view.findViewById<Button>(R.id.btnRecordKey)
        val textRecordStatus = view.findViewById<TextView>(R.id.textRecordStatus)
        val editKeyCode = view.findViewById<EditText>(R.id.editKeyCode)
        val editScanCode = view.findViewById<EditText>(R.id.editScanCode)
        val textKeyLabel = view.findViewById<TextView>(R.id.textKeyLabel)
        val editX = view.findViewById<EditText>(R.id.editX)
        val editY = view.findViewById<EditText>(R.id.editY)
        val btnPickFromScreenshot = view.findViewById<Button>(R.id.btnPickFromScreenshot)

        fun updateKeyLabel() {
            val kc = editKeyCode.text.toString().toIntOrNull() ?: 0
            val sc = editScanCode.text.toString().toIntOrNull() ?: 0
            val label = if (kc != 0) KeyEvent.keyCodeToString(kc) else "(keyCodeなし)"
            textKeyLabel.text = "キー表示: $label / scanCode=$sc"
        }

        editName.setText(working.name)
        editKeyCode.setText(working.keyCode.toString())
        editScanCode.setText(working.scanCode.toString())
        editX.setText(working.x.toString())
        editY.setText(working.y.toString())
        updateKeyLabel()

        fun bindNudge(btnId: Int, target: EditText, delta: Int) {
            view.findViewById<Button>(btnId).setOnClickListener {
                val v = target.text.toString().toIntOrNull() ?: 0
                target.setText((v + delta).coerceAtLeast(0).toString())
            }
        }
        bindNudge(R.id.btnXMinus10, editX, -10)
        bindNudge(R.id.btnXMinus1, editX, -1)
        bindNudge(R.id.btnXPlus1, editX, +1)
        bindNudge(R.id.btnXPlus10, editX, +10)
        bindNudge(R.id.btnYMinus10, editY, -10)
        bindNudge(R.id.btnYMinus1, editY, -1)
        bindNudge(R.id.btnYPlus1, editY, +1)
        bindNudge(R.id.btnYPlus10, editY, +10)

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { updateKeyLabel() }
        }
        editKeyCode.addTextChangedListener(watcher)
        editScanCode.addTextChangedListener(watcher)

        var recording = false
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (isNew) R.string.dialog_add_title else R.string.dialog_edit_title)
            .setView(view)
            .setPositiveButton(R.string.btn_save, null)
            .setNegativeButton(R.string.btn_cancel, null)
            .apply { if (!isNew) setNeutralButton(R.string.btn_delete, null) }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = editName.text.toString().trim().ifEmpty { "ボタン" }
                val keyCode = editKeyCode.text.toString().toIntOrNull() ?: 0
                val scanCode = editScanCode.text.toString().toIntOrNull() ?: 0
                val x = editX.text.toString().toIntOrNull() ?: 0
                val y = editY.text.toString().toIntOrNull() ?: 0
                if (keyCode == 0 && scanCode == 0) {
                    Toast.makeText(this, "keyCode か scanCode を設定してください（Record推奨）", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                working.name = name
                working.keyCode = keyCode
                working.scanCode = scanCode
                working.x = x.coerceAtLeast(0)
                working.y = y.coerceAtLeast(0)
                if (isNew) {
                    config.mappings.add(working)
                } else {
                    val idx = mappingIndex!!
                    if (idx in config.mappings.indices) {
                        working.enabled = config.mappings[idx].enabled
                        config.mappings[idx] = working
                    } else {
                        config.mappings.add(working)
                    }
                }
                saveAndRefresh()
                dialog.dismiss()
            }
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
                if (!isNew) {
                    val idx = mappingIndex!!
                    if (idx in config.mappings.indices) config.mappings.removeAt(idx)
                    saveAndRefresh()
                }
                dialog.dismiss()
            }
        }

        dialog.setOnKeyListener { _, keyCode, event ->
            if (!recording) return@setOnKeyListener false
            if (event.action == KeyEvent.ACTION_DOWN) {
                editKeyCode.setText(keyCode.toString())
                editScanCode.setText(event.scanCode.toString())
                updateKeyLabel()
                textRecordStatus.text = "記録: ${KeyEvent.keyCodeToString(keyCode)} (keyCode=$keyCode, scanCode=${event.scanCode})"
                recording = false
                btnRecord.text = getString(R.string.btn_record_key)
                Toast.makeText(this, R.string.msg_key_recorded, Toast.LENGTH_SHORT).show()
                return@setOnKeyListener true
            }
            if (event.action == KeyEvent.ACTION_UP) return@setOnKeyListener true
            false
        }

        btnRecord.setOnClickListener {
            recording = !recording
            if (recording) {
                btnRecord.text = getString(R.string.btn_recording)
                textRecordStatus.text = getString(R.string.msg_record_prompt)
            } else {
                btnRecord.text = getString(R.string.btn_record_key)
                textRecordStatus.text = ""
            }
        }

        btnPickFromScreenshot.setOnClickListener {
            val uri = screenshotUri
            if (uri == null) {
                Toast.makeText(this, R.string.msg_select_screenshot_first, Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            pendingCoordX = editX.text.toString().toIntOrNull() ?: 0
            pendingCoordY = editY.text.toString().toIntOrNull() ?: 0
            stashDialogWorkingValues(
                mappingIndex = mappingIndex,
                name = editName.text.toString(),
                keyCode = editKeyCode.text.toString().toIntOrNull() ?: 0,
                scanCode = editScanCode.text.toString().toIntOrNull() ?: 0,
                x = pendingCoordX ?: 0,
                y = pendingCoordY ?: 0,
                enabled = working.enabled
            )
            val intent = Intent(this, CoordinatePickerActivity::class.java).apply {
                putExtra(CoordinatePickerActivity.EXTRA_IMAGE_URI, uri.toString())
                putExtra(CoordinatePickerActivity.EXTRA_X, pendingCoordX ?: 0)
                putExtra(CoordinatePickerActivity.EXTRA_Y, pendingCoordY ?: 0)
                putExtra(CoordinatePickerActivity.EXTRA_SCREEN_W, config.screenWidth)
                putExtra(CoordinatePickerActivity.EXTRA_SCREEN_H, config.screenHeight)
            }
            dialog.dismiss()
            startActivityForResult(intent, REQ_PICK_COORDS)
        }

        dialog.show()
    }

    // -----------------------------
    // Root import/export
    // -----------------------------

    private fun hasStoragePermission(): Boolean {
        val read = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        val write = ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        return read && write
    }

    private fun ensureStoragePermissionThen(action: Int, block: () -> Unit) {
        if (hasStoragePermission()) {
            block()
            return
        }
        pendingRootAction = action
        ActivityCompat.requestPermissions(
            this,
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE),
            when (action) {
                ACTION_EXPORT_ROOT -> REQ_STORAGE_PERMISSION_EXPORT
                ACTION_SCAN_ROOT_IMAGES -> REQ_STORAGE_PERMISSION_ROOT_IMAGE
                else -> REQ_STORAGE_PERMISSION_ROOT
            }
        )
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        if (!granted) {
            Toast.makeText(this, R.string.msg_storage_permission_needed, Toast.LENGTH_LONG).show()
            pendingRootAction = ACTION_NONE
            return
        }
        val action = pendingRootAction
        pendingRootAction = ACTION_NONE
        when (action) {
            ACTION_IMPORT_ROOT -> importFromRoot()
            ACTION_EXPORT_ROOT -> exportToRoot()
            ACTION_SCAN_ROOT_IMAGES -> pickScreenshotFromRoot()
        }
    }

    private fun scanRootFiles(showToastIfMissing: Boolean) {
        val files = if (hasStoragePermission()) StorageUtil.findPresetFiles(this) else emptyList()
        val msg = if (files.isEmpty()) {
            "ルート検出: (なし)  ※ ${StorageUtil.PRESET_FILE_NAME} を /sdcard/ 直下に置けます"
        } else {
            "ルート検出:\n" + files.joinToString("\n") { "・${it.absolutePath}" }
        }
        textRootFiles.text = msg
        if (showToastIfMissing && files.isEmpty()) {
            Toast.makeText(this, R.string.msg_no_preset_found, Toast.LENGTH_SHORT).show()
        }
    }

    private fun importFromRoot() {
        val files = StorageUtil.findPresetFiles(this)
        scanRootFiles(showToastIfMissing = false)
        if (files.isEmpty()) {
            Toast.makeText(this, R.string.msg_no_preset_found, Toast.LENGTH_LONG).show()
            return
        }
        val labels = files.map { it.absolutePath }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("インポートするJSONを選択")
            .setItems(labels) { _, which ->
                val file = files[which]
                try {
                    val imported = StorageUtil.importFromFile(file)
                    config = imported
                    saveAndRefresh()
                    Toast.makeText(this, "インポートしました: ${file.name}", Toast.LENGTH_SHORT).show()
                } catch (t: Throwable) {
                    Toast.makeText(this, "インポート失敗: ${t.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun exportToRoot() {
        try {
            // Ensure current screen size edits are applied.
            val w = editScreenW.text.toString().toIntOrNull() ?: config.screenWidth
            val h = editScreenH.text.toString().toIntOrNull() ?: config.screenHeight
            config.screenWidth = w.coerceAtLeast(1)
            config.screenHeight = h.coerceAtLeast(1)
            Prefs.saveConfig(this, config)

            val written = StorageUtil.exportToRoot(this, config)
            val msg = "エクスポート先:\n" + written.joinToString("\n") { it.absolutePath }
            scanRootFiles(showToastIfMissing = false)
            AlertDialog.Builder(this)
                .setTitle("エクスポート完了")
                .setMessage(msg)
                .setPositiveButton("OK", null)
                .show()
        } catch (t: Throwable) {
            Toast.makeText(this, "エクスポート失敗: ${t.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun pickScreenshotFromRoot() {
        val images = StorageUtil.findImageFiles(this)
        if (images.isEmpty()) {
            Toast.makeText(this, "ルート直下に画像が見つかりません（/sdcard/ または ${getExternalFilesDir(null)?.absolutePath}）", Toast.LENGTH_LONG).show()
            return
        }
        val labels = images.map { "${it.name} (${it.parent})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("スクリーンショット画像を選択")
            .setItems(labels) { _, which ->
                val file = images[which]
                val uri = Uri.fromFile(file)
                screenshotUri = uri
                Prefs.setScreenshotUri(this, uri.toString())
                textScreenshotName.text = uri.toString()
                Toast.makeText(this, "画像を選択: ${file.name}", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    // -----------------------------
    // Optional overlay editor (explicit only)
    // -----------------------------

    private fun launchOverlayEditor() {
        // Overlay permission is ONLY requested/used here (explicit user action).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (!Settings.canDrawOverlays(this)) {
                AlertDialog.Builder(this)
                    .setTitle("オーバーレイ権限が必要です")
                    .setMessage(getString(R.string.msg_overlay_permission_needed))
                    .setPositiveButton("設定を開く") { _, _ ->
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                        startActivity(intent)
                    }
                    .setNegativeButton(R.string.btn_cancel, null)
                    .show()
                return
            }
        }
        // Permission granted or not required: start overlay editor service.
        val intent = Intent(this, OverlayEditorService::class.java).apply {
            putExtra(OverlayEditorService.EXTRA_SCREEN_W, config.screenWidth)
            putExtra(OverlayEditorService.EXTRA_SCREEN_H, config.screenHeight)
            // Default point: center
            putExtra(OverlayEditorService.EXTRA_X, config.screenWidth / 2)
            putExtra(OverlayEditorService.EXTRA_Y, config.screenHeight / 2)
        }
        startService(intent)
    }

    // -----------------------------
    // Activity results
    // -----------------------------

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)

        if (requestCode == REQ_PICK_TARGET_APP) {
            if (resultCode == Activity.RESULT_OK) {
                val pkg = data?.getStringExtra(AppPickerActivity.EXTRA_PACKAGE_NAME)?.trim().orEmpty()
                if (pkg.isNotEmpty()) {
                    config.targetPackage = pkg
                    saveAndRefresh()
                }
            }
            return
        }

        if (requestCode == REQ_PICK_SCREENSHOT) {
            if (resultCode == Activity.RESULT_OK) {
                val uri = data?.data
                if (uri != null) {
                    try {
                        contentResolver.takePersistableUriPermission(
                            uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                        )
                    } catch (_: Throwable) {
                        // Some providers don't support persistable permission; still usable now.
                    }
                    screenshotUri = uri
                    Prefs.setScreenshotUri(this, uri.toString())
                    textScreenshotName.text = uri.toString()
                }
            }
            return
        }

        if (requestCode == REQ_PICK_COORDS) {
            if (resultCode == Activity.RESULT_OK && data != null) {
                val x = data.getIntExtra(CoordinatePickerActivity.EXTRA_X, pendingCoordX ?: 0)
                val y = data.getIntExtra(CoordinatePickerActivity.EXTRA_Y, pendingCoordY ?: 0)
                val stashed = stashedEditMapping
                if (stashed != null) {
                    stashed.x = x
                    stashed.y = y
                    reopenStashedEditDialog()
                }
            } else {
                // Cancelled: reopen stashed dialog with original coords.
                if (stashedEditMapping != null) {
                    reopenStashedEditDialog()
                }
            }
            return
        }

        if (requestCode == REQ_IMPORT_SAF) {
            if (resultCode == Activity.RESULT_OK) {
                val uri = data?.data ?: return
                try {
                    val imported = StorageUtil.importFromUri(contentResolver, uri)
                    config = imported
                    saveAndRefresh()
                    Toast.makeText(this, R.string.msg_imported, Toast.LENGTH_SHORT).show()
                } catch (t: Throwable) {
                    Toast.makeText(this, "インポート失敗: ${t.message}", Toast.LENGTH_LONG).show()
                }
            }
            return
        }

        if (requestCode == REQ_EXPORT_SAF) {
            if (resultCode == Activity.RESULT_OK) {
                val uri = data?.data ?: return
                try {
                    // apply screen size edits
                    val w = editScreenW.text.toString().toIntOrNull() ?: config.screenWidth
                    val h = editScreenH.text.toString().toIntOrNull() ?: config.screenHeight
                    config.screenWidth = w.coerceAtLeast(1)
                    config.screenHeight = h.coerceAtLeast(1)
                    StorageUtil.exportToUri(contentResolver, uri, config)
                    Prefs.saveConfig(this, config)
                    refreshUi()
                    Toast.makeText(this, R.string.msg_exported, Toast.LENGTH_SHORT).show()
                } catch (t: Throwable) {
                    Toast.makeText(this, "エクスポート失敗: ${t.message}", Toast.LENGTH_LONG).show()
                }
            }
            return
        }
    }
}
