using System.Text.Json;

namespace PcSteuerung.Desktop;

/// <summary>
/// Kleine Einstellungen der Desktop-App (bisher nur der Watchdog).
/// Liegt im Datenordner des Agenten: %LOCALAPPDATA%\PC Steuerung.
/// </summary>
internal sealed class DesktopSettings
{
    public bool AutoStart { get; set; } = true;

    /// <summary>
    /// Mini-Agent beim Anmelden mit Windows starten (HKCU-Run). Standard an:
    /// er bleibt der Dauerlaeufer fuer Android (Service starten/schliessen).
    /// </summary>
    public bool MiniAgentAutoStart { get; set; } = true;

    /// <summary>
    /// Service beim Anmelden automatisch starten. Der Mini-Agent startet ihn
    /// dann beim eigenen Start einmalig (Echtbetrieb, gespeicherte Bind-Adresse).
    /// </summary>
    public bool ServiceAutoStart { get; set; } = true;

    /// <summary>
    /// Mini-Agent im LAN erreichbar machen (Bind 0.0.0.0 auf Port 8001) statt
    /// nur localhost. Schreibende Aufrufe von aussen brauchen eine
    /// Admin-Anmeldung aus credentials.json.
    /// </summary>
    public bool MiniLan { get; set; }

    /// <summary>
    /// Anzeige-Cache des Web-UI-Zustands. Massgeblich ist der Agent selbst
    /// (webui.json); Service-Start/-Stop aendert die Web-UI nicht.
    /// </summary>
    public bool WebUiEnabled { get; set; } = true;

    /// <summary>
    /// Bind-Adresse des Agenten: <c>0.0.0.0</c> (LAN, Standard),
    /// <c>127.0.0.1</c> (nur PC) oder eine eigene gueltige IP-Adresse.
    /// </summary>
    public string BindAddress { get; set; } = "0.0.0.0";

    private static string FilePath => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "PC Steuerung",
        "desktop-settings.json");

    public static DesktopSettings Load()
    {
        try
        {
            if (File.Exists(FilePath))
            {
                var json = File.ReadAllText(FilePath);
                return JsonSerializer.Deserialize<DesktopSettings>(json) ?? new DesktopSettings();
            }
        }
        catch
        {
            // Kaputte Datei darf den Start nicht verhindern -> Standardwerte.
        }

        return new DesktopSettings();
    }

    public void Save()
    {
        try
        {
            string directory = Path.GetDirectoryName(FilePath)!;
            Directory.CreateDirectory(directory);
            File.WriteAllText(FilePath, JsonSerializer.Serialize(this));
        }
        catch
        {
            // Einstellung ist nicht kritisch.
        }
    }
}
