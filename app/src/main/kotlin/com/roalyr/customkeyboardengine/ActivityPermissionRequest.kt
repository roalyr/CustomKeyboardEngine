package com.roalyr.customkeyboardengine

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat

/**
 * Transparent activity used to request system permissions (Overlay and Storage).
 * This activity handles the intent-based permission requests and provides feedback via Toasts.
 */
class ActivityPermissionRequest : AppCompatActivity() {

    companion object {
        private const val TAG = "ActivityPermissionRequest"

        // Launch specific permission request
        fun startPermissionRequest(context: Context, permissionType: String) {
            val intent = Intent(context, ActivityPermissionRequest::class.java).apply {
                putExtra(Constants.PermissionTypes.EXTRA_TYPE, permissionType)
            }
            context.startActivity(intent)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val permissionType = intent.getStringExtra(Constants.PermissionTypes.EXTRA_TYPE)
        when (permissionType) {
            Constants.PermissionTypes.OVERLAY -> requestOverlayPermission()
            Constants.PermissionTypes.STORAGE -> requestStoragePermissions()
            Constants.PermissionTypes.BLUETOOTH -> requestBluetoothPermissions()
            else -> {
                Log.e(TAG, "Unknown permission type: $permissionType")
                Toast.makeText(this, getString(R.string.error_unknown_permission), Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    private fun requestOverlayPermission() {
        val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).apply {
            data = Uri.parse("package:$packageName")
        }
        startActivity(intent)
        finish()
    }

    private fun requestStoragePermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE),
                Constants.RequestCodes.STORAGE_PERMISSIONS
            )
        } else {
            //Log.i(TAG, "Storage permission not required for Android 10+")
            Toast.makeText(this, getString(R.string.info_storage_not_required), Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    private fun requestBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_ADVERTISE
                ),
                Constants.RequestCodes.BLUETOOTH_PERMISSIONS
            )
        } else {
            Toast.makeText(this, getString(R.string.info_bluetooth_not_required), Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        finish()
    }
}
