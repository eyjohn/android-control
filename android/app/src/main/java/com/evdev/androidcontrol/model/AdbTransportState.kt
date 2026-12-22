package com.evdev.androidcontrol.model

enum class AdbTransportState {
    OFF,      // 1: Neither TCP 5555 nor Wireless Debugging TLS active
    WIFI_TLS, // 2: Wireless Debugging TLS active (Wi-Fi only, temporary step)
    TCP_5555  // 3: Classic TCP 5555 active (5G + Wi-Fi, persists until reboot)
}
