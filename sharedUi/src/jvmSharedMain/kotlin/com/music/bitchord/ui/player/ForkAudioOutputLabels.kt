package com.music.bitchord.ui.player

/**
 * Fork: the PC's name for its own output (Desktop Revived v1.10.1 `AudioOutputLabels.kt`,
 * `desktopOutputLabels`). On the PC the [AudioOutputKind.PHONE] row is the system's default output
 * (`DesktopPlayerHost`), named "System default" in the picker; under the player it reads as the
 * computer, "Alex’s Desktop" or "This Desktop", as the phone's reads "Alex’s Phone" / "This phone".
 * External routes (Bluetooth, USB, HDMI, …) keep their own names.
 *
 * Returns null, leaving upstream's label, on the phone ([desktop] is [forkWidePlayer], false on
 * Android) and for every route other than the local one. English only, as the PC's other texts that
 * have no phone string.
 */
internal fun forkDesktopOutputLabel(
    device: AudioOutputDevice?,
    accountName: String?,
    desktop: Boolean = forkWidePlayer,
): String? {
    if (!desktop) return null
    if (device != null && device.kind != AudioOutputKind.PHONE) return null
    val firstName = accountName?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.isNotBlank() }
    return if (firstName != null) "$firstName’s Desktop" else "This Desktop"
}
