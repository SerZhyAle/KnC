package com.sza.knc.desktop.ui

import com.sza.knc.desktop.DesktopLog
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Win32Exception
import com.sun.jna.platform.win32.WinReg
import java.util.Locale

/**
 * Reads Windows dark/light preference from HKCU Personalize\AppsUseLightTheme (APP-STYLE section 2).
 * Never throws on missing keys or non-Windows hosts.
 */
object DesktopSystemTheme {
    private const val PERSONALIZE_KEY = "Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"
    private const val APPS_USE_LIGHT_VALUE = "AppsUseLightTheme"

    fun isSystemDark(): Boolean {
        val osName = System.getProperty("os.name").orEmpty().lowercase(Locale.ROOT)
        if (!osName.contains("win")) return false
        return try {
            if (!Advapi32Util.registryValueExists(WinReg.HKEY_CURRENT_USER, PERSONALIZE_KEY, APPS_USE_LIGHT_VALUE)) {
                false
            } else {
                Advapi32Util.registryGetIntValue(WinReg.HKEY_CURRENT_USER, PERSONALIZE_KEY, APPS_USE_LIGHT_VALUE) == 0
            }
        } catch (exception: Win32Exception) {
            DesktopLog.warn("Could not read Windows theme preference", exception)
            false
        } catch (exception: UnsatisfiedLinkError) {
            DesktopLog.warn("Windows registry API unavailable for theme detection", exception)
            false
        }
    }
}
