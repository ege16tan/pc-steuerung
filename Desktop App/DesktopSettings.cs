using System.Text.Json;

namespace PcSteuerung.Desktop;

/// <summary>
/// Kleine Einstellungen der Desktop-App (Watchdog, Mini-Agent, Listener).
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
    /// Mini-Agent im LAN erreichbar machen (Bind 0.0.0.0 auf dem Mini-Port, Standard 8001) statt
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

    /// <summary>
    /// Port des Haupt-Agenten; 8000 bleibt fuer bestehende Installationen erhalten,
    /// Neuinstallationen starten mit 47821 (wie im Rust-Agenten).
    /// </summary>
    public int MainPort { get; set; } = 8000;

    private static string FilePath => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "PC Steuerung",
        "desktop-settings.json");

    /// <summary>Liest die Datei von Platte; false, wenn sie fehlt oder unlesbar ist.</summary>
    private static bool TryReadFromDisk(out DesktopSettings settings)
    {
        settings = new DesktopSettings();
        try
        {
            if (!File.Exists(FilePath))
            {
                return false;
            }

            var json = File.ReadAllText(FilePath);
            DesktopSettings? parsed = JsonSerializer.Deserialize<DesktopSettings>(json);
            if (parsed is null)
            {
                return false;
            }

            // Wie im Rust-Agenten: ungueltiger Port in vorhandener Datei -> 8000.
            if (parsed.MainPort is < 1 or > 65535)
            {
                parsed.MainPort = 8000;
            }

            if (string.IsNullOrWhiteSpace(parsed.BindAddress))
            {
                parsed.BindAddress = "0.0.0.0";
            }

            settings = parsed;
            return true;
        }
        catch
        {
            return false;
        }
    }

    /// <summary>
    /// Legacy-Installation: Datenordner enthaelt schon Zugangsdaten/Token/Geraet,
    /// aber noch keine desktop-settings.json (wie `persisted_main_port` in main.rs).
    /// </summary>
    private static bool HasLegacyFiles(string dataDirectory) =>
        File.Exists(Path.Combine(dataDirectory, "credentials.json")) ||
        File.Exists(Path.Combine(dataDirectory, "device.json")) ||
        File.Exists(Path.Combine(dataDirectory, "token.json"));

    /// <summary>Aktuelle Listener-Einstellungen von Platte (null = Datei fehlt/kaputt).</summary>
    public static DesktopSettings? LoadExisting()
    {
        return TryReadFromDisk(out DesktopSettings existing) ? existing : null;
    }

    public static DesktopSettings Load()
    {
        bool hadSettingsFile = File.Exists(FilePath);
        if (TryReadFromDisk(out DesktopSettings existing))
        {
            return existing;
        }

        string dataDirectory = Path.GetDirectoryName(FilePath)!;
        bool legacyInstall = hadSettingsFile || HasLegacyFiles(dataDirectory);
        var defaults = new DesktopSettings { MainPort = legacyInstall ? 8000 : 47821 };
        defaults.Save();
        return defaults;
    }

    /// <summary>Speichert die Einstellungen; Bind-Adresse und Port bleiben von Platte erhalten.</summary>
    public bool Save() => SaveMerged();

    /// <summary>
    /// Speichert die Einstellungen atomar. Bind-Adresse und Haupt-Port werden dabei aus der
    /// aktuellen Datei uebernommen, weil die Web-UI sie parallel aendern kann. Nur wenn der
    /// Aufrufer sie selbst geaendert hat (changedBind/changedMainPort), gilt sein Wert.
    /// Nach Erfolg stehen die uebernommenen Werte auch in diesem Objekt.
    /// </summary>
    public bool SaveMerged(string? changedBind = null, int? changedMainPort = null)
    {
        if (TryReadFromDisk(out DesktopSettings onDisk))
        {
            BindAddress = changedBind ?? onDisk.BindAddress;
            MainPort = changedMainPort ?? onDisk.MainPort;
        }
        else
        {
            if (!string.IsNullOrWhiteSpace(changedBind))
            {
                BindAddress = changedBind.Trim();
            }

            if (changedMainPort is >= 1 and <= 65535)
            {
                MainPort = changedMainPort.Value;
            }
        }

        if (string.IsNullOrWhiteSpace(BindAddress))
        {
            BindAddress = "0.0.0.0";
        }

        if (MainPort is < 1 or > 65535)
        {
            MainPort = 8000;
        }

        string? temporaryPath = null;
        try
        {
            string directory = Path.GetDirectoryName(FilePath)!;
            Directory.CreateDirectory(directory);
            temporaryPath = Path.Combine(
                directory,
                Path.GetFileName(FilePath) + "." + Environment.ProcessId + "." +
                Guid.NewGuid().ToString("N") + ".tmp");
            File.WriteAllText(temporaryPath, JsonSerializer.Serialize(this));
            File.Move(temporaryPath, FilePath, overwrite: true);
            temporaryPath = null;
            return true;
        }
        catch
        {
            try
            {
                if (temporaryPath != null && File.Exists(temporaryPath))
                {
                    File.Delete(temporaryPath);
                }
            }
            catch
            {
                // Ein temporaerer Rest verhindert den naechsten atomaren Schreibversuch nicht.
            }

            return false;
        }
    }
}
