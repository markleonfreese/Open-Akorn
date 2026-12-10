package com.openakorn.app

import android.bluetooth.BluetoothGattCharacteristic

/** Chooses a read-only GATT status subscription supported by the characteristic. */
internal object BleStatusSubscription {
    enum class Mode {
        NOTIFY,
        INDICATE,
    }

    fun modeFor(properties: Int): Mode? = when {
        properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 -> Mode.NOTIFY
        properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0 -> Mode.INDICATE
        else -> null
    }

    fun descriptorValue(mode: Mode): ByteArray = when (mode) {
        // Bluetooth GATT CCCD values are little-endian bit flags: notify=0x0001,
        // indicate=0x0002. Keep this pure so the selection is unit-testable.
        Mode.NOTIFY -> byteArrayOf(0x01, 0x00)
        Mode.INDICATE -> byteArrayOf(0x02, 0x00)
    }
}
