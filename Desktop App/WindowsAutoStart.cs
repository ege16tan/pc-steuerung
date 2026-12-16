using Microsoft.Win32;

namespace PcSteuerung.Desktop;

/// <summary>
/// Legacy-Autostart des Mini-Agenten als Benutzerprozess (HKCU, kein Admin noetig).
///
/// Regulaer laeuft der Mini-Agent als Windows-Dienst <c>pc-mini-agent</c>
/// (SCM, start= auto, LocalSystem) und braucht keinen Run-Eintrag. Dieser
/// Eintrag unter <c>HKCU\Software\Microsoft\Windows\CurrentVersion\Run</c>
/// bleibt nur als Fallback fuer Dev/Portable-Installationen ohne Dienst.
/// </summary>
internal static class WindowsAutoStart
{
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string ValueName = "PCMiniAgent";

    /// <summary>Ist der Mini-Agent als Autostart eingetragen?</summary>
    public static bool IsEnabled()
    {
        try
        {
            using RegistryKey? key = Registry.CurrentUser.OpenSubKey(RunKey, writable: false);
            return key?.GetValue(ValueName) is string value && !string.IsNullOrWhiteSpace(value);
        }
        catch
        {
            return false;
        }
    }

    /// <summary>
    /// Traegt den Mini-Agenten ein oder entfernt den Eintrag.
    /// Liefert <c>false</c>, wenn Windows den Eintrag nicht schreiben liess
    /// oder beim Einschalten kein EXE-Pfad bekannt ist.
    /// </summary>
    public static bool SetEnabled(bool enabled, string? exePath)
    {
        try
        {
            using RegistryKey key = Registry.CurrentUser.CreateSubKey(RunKey, writable: true);
            if (!enabled)
            {
                key.DeleteValue(ValueName, throwOnMissingValue: false);
                return true;
            }

            if (string.IsNullOrWhiteSpace(exePath) || !File.Exists(exePath))
            {
                return false;
            }

            key.SetValue(ValueName, $"\"{exePath}\"", RegistryValueKind.String);
            return true;
        }
        catch
        {
            return false;
        }
    }
}
