using System.Diagnostics;
using System.Net.Http;
using System.Text.Json;
using System.Threading;
using Microsoft.Win32;

namespace PcSteuerung.Desktop;

/// <summary>Letzte RAM-Bereinigung laut `GET /status` (fuer die Windows-Benachrichtigung).</summary>
internal sealed record MemoryCleanNotice(
    long Seq,
    long BeforeUsedMb,
    long AfterUsedMb,
    long FreedMb,
    int Trimmed);

/// <summary>Antwort von `GET /status`, soweit die App sie braucht.</summary>
internal sealed record ServiceStatus(
    string PowerPlan,
    int PendingShutdown,
    string BindAddress,
    bool WebUiEnabled,
    MemoryCleanNotice? MemoryClean);

/// <summary>
/// Antwort von `GET /mini/ping`. <see cref="LastStopSeconds"/> /
/// <see cref="LastStopRemote"/> sagen, ob der Service zuletzt von aussen
/// (z. B. vom Handy) gestoppt wurde - dann pausiert der Watchdog.
/// </summary>
internal sealed record MiniPing(
    bool MainRunning,
    int? LastStopSeconds,
    bool LastStopRemote);

/// <summary>
/// Steuert den lokalen Rust-Dienst `pc-agent.exe`: Prozess starten/stoppen und
/// HTTP-Aufrufe gegen den lokalen Service (Port aus `desktop-settings.json`,
/// Neuanlage 47821, Altinstallation 8000). In der Oberflaeche heisst das
/// immer "Service", der Dateiname bleibt technisch `pc-agent.exe`.
///
/// Zusaetzlich kennt die Klasse den dauerhaft laufenden Mini-Agenten
/// (`pc-mini-agent.exe`, Port `PC_AGENT_MINI_PORT` bzw. 8001), der den Service
/// auf Anforderung startet.
/// </summary>
internal sealed class AgentController
{
    public int Port { get; private set; } = 8000;

    /// <summary>Port des Mini-Agenten (per `PC_AGENT_MINI_PORT` aenderbar).</summary>
    public static readonly int MiniPort = ResolvePort("PC_AGENT_MINI_PORT", 8001);

    private const string ExeName = "pc-agent.exe";
    private const string MiniExeName = "pc-mini-agent.exe";
    private const string MiniServiceName = "pc-mini-agent";
    private const string MiniServiceRegistryKey = @"SYSTEM\CurrentControlSet\Services\pc-mini-agent";
    private static readonly TimeSpan StatusTimeout = TimeSpan.FromMilliseconds(1500);
    private static readonly TimeSpan ActionTimeout = TimeSpan.FromSeconds(6);

    private readonly HttpClient _http = new()
    {
        // Zeitlimits kommen pro Aufruf (Status kurz, Aktionen laenger).
        Timeout = Timeout.InfiniteTimeSpan,
    };

    /// <summary>Basis-URL des Service, passend zur eingestellten Bind-Adresse.</summary>
    private Uri _serviceBase = BuildServiceBase("0.0.0.0", 8000);
    private readonly HttpClient _mini = new()
    {
        BaseAddress = new Uri($"http://127.0.0.1:{MiniPort}/"),
        Timeout = Timeout.InfiniteTimeSpan,
    };

    /// <summary>Pfad zu `pc-agent.exe` (null = nicht gefunden).</summary>
    public string? ExePath { get; } = ResolveExecutable(ExeName, "PC_AGENT_EXE");

    /// <summary>Pfad zu `pc-mini-agent.exe` (null = nicht gefunden).</summary>
    public string? MiniExePath { get; } = ResolveExecutable(MiniExeName, "PC_AGENT_MINI_EXE");

    public bool ExeFound => ExePath != null;

    public bool MiniExeFound => MiniExePath != null;

    /// <summary>Basis-URL des Service passend zur eingestellten Bind-Adresse.</summary>
    public Uri ServiceUrl => _serviceBase;

    private static int ResolvePort(string name, int fallback) =>
        int.TryParse(Environment.GetEnvironmentVariable(name), out int value) &&
        value is > 0 and <= 65535
            ? value
            : fallback;

    /// <summary>
    /// Passt die HTTP-Basis an die Bind-Adresse an. `0.0.0.0`/`::`/leer werden
    /// als localhost angesprochen, eine eigene IP direkt.
    /// </summary>
    public void SetServiceHost(string bindAddress, int port)
    {
        Port = port is > 0 and <= 65535 ? port : 8000;
        _serviceBase = BuildServiceBase(bindAddress, Port);
    }

    private static Uri BuildServiceBase(string bindAddress, int port)
    {
        string host = string.IsNullOrWhiteSpace(bindAddress) ? "127.0.0.1" : bindAddress.Trim();
        if (host is "0.0.0.0" or "::" or "*")
        {
            host = "127.0.0.1";
        }

        if (host.Contains(':'))
        {
            host = $"[{host}]";
        }

        // Ungueltige/alten gespeicherten Bind-Adressen duerfen die App nicht
        // beim Start abstuerzen lassen: Fallback auf localhost.
        var fallback = new Uri($"http://127.0.0.1:{port}/");
        if (!Uri.TryCreate($"http://{host}:{port}/", UriKind.Absolute, out Uri? candidate))
        {
            return fallback;
        }
        // Nur eine reine http-Basis ohne Pfad/Query/Benutzerinfo akzeptieren.
        if (candidate.Scheme != Uri.UriSchemeHttp
            || candidate.Port != port
            || candidate.AbsolutePath != "/"
            || candidate.UserInfo.Length > 0
            || candidate.Query.Length > 0
            || candidate.Fragment.Length > 0)
        {
            return fallback;
        }
        return candidate;
    }

    /// <summary>`GET /status`; null = keine (brauchbare) Antwort.</summary>
    public async Task<ServiceStatus?> GetStatusAsync()
    {
        using var cts = new CancellationTokenSource(StatusTimeout);
        try
        {
            using HttpResponseMessage response = await _http.GetAsync(new Uri(_serviceBase, "status"), cts.Token)
                .ConfigureAwait(false);
            if (!response.IsSuccessStatusCode)
            {
                return null;
            }

            string body = await response.Content.ReadAsStringAsync(cts.Token).ConfigureAwait(false);
            using JsonDocument document = JsonDocument.Parse(body);
            JsonElement root = document.RootElement;
            MemoryCleanNotice? memoryClean = null;
            if (root.TryGetProperty("memory_clean", out JsonElement clean) &&
                clean.ValueKind == JsonValueKind.Object)
            {
                memoryClean = new MemoryCleanNotice(
                    Seq: clean.TryGetProperty("seq", out JsonElement seq) &&
                        seq.ValueKind == JsonValueKind.Number && seq.TryGetInt64(out long seqValue)
                            ? seqValue
                            : 0,
                    BeforeUsedMb: clean.TryGetProperty("before_used_mb", out JsonElement before) &&
                        before.ValueKind == JsonValueKind.Number && before.TryGetInt64(out long beforeValue)
                            ? beforeValue
                            : 0,
                    AfterUsedMb: clean.TryGetProperty("after_used_mb", out JsonElement after) &&
                        after.ValueKind == JsonValueKind.Number && after.TryGetInt64(out long afterValue)
                            ? afterValue
                            : 0,
                    FreedMb: clean.TryGetProperty("freed_mb", out JsonElement freed) &&
                        freed.ValueKind == JsonValueKind.Number && freed.TryGetInt64(out long freedValue)
                            ? freedValue
                            : 0,
                    Trimmed: clean.TryGetProperty("trimmed", out JsonElement trimmed) &&
                        trimmed.ValueKind == JsonValueKind.Number && trimmed.TryGetInt32(out int trimmedValue)
                            ? trimmedValue
                            : 0);
            }
            return new ServiceStatus(
                PowerPlan: root.TryGetProperty("power_plan", out JsonElement plan) &&
                    plan.ValueKind == JsonValueKind.String
                        ? plan.GetString() ?? "?"
                        : "?",
                PendingShutdown: root.TryGetProperty("pending_shutdown", out JsonElement pending) &&
                    pending.ValueKind == JsonValueKind.Number &&
                    pending.TryGetInt32(out int seconds)
                        ? Math.Max(seconds, 0)
                        : 0,
                BindAddress: root.TryGetProperty("bind_address", out JsonElement bind) &&
                    bind.ValueKind == JsonValueKind.String
                        ? bind.GetString() ?? "0.0.0.0"
                        : "0.0.0.0",
                WebUiEnabled: !root.TryGetProperty("webui_enabled", out JsonElement webui) ||
                    webui.ValueKind != JsonValueKind.False,
                MemoryClean: memoryClean);
        }
        catch
        {
            return null;
        }
    }

    /// <summary>POST auf den Dienst; null = Erfolg, sonst ein kurzer Fehlertext.</summary>
    public async Task<string?> PostAsync(string path)
    {
        using var cts = new CancellationTokenSource(ActionTimeout);
        try
        {
            using var request = new HttpRequestMessage(HttpMethod.Post, new Uri(_serviceBase, path.TrimStart('/')));
            // Der Dienst verlangt fuer schreibende Aufrufe von localhost diese
            // Kopfzeile (Schutz gegen fremde Webseiten).
            request.Headers.TryAddWithoutValidation("X-PC-Steuerung", "1");
            using HttpResponseMessage response = await _http.SendAsync(request, cts.Token)
                .ConfigureAwait(false);
            return response.IsSuccessStatusCode ? null : $"HTTP {(int)response.StatusCode}";
        }
        catch (OperationCanceledException)
        {
            return "Zeitueberschreitung";
        }
        catch (Exception error)
        {
            return error.Message;
        }
    }

    /// <summary>Schaltet nur die Web-UI des Service (nicht den Service selbst).</summary>
    public Task<string?> SetWebUiAsync(bool enabled) =>
        PostAsync($"webui?enabled={(enabled ? 1 : 0)}");

    /// <summary>Antwortet der Mini-Agent auf `GET /mini/ping`?</summary>
    public async Task<bool> IsMiniRunningAsync() =>
        await GetMiniPingAsync().ConfigureAwait(false) is not null;

    /// <summary>
    /// Ist der Mini-Agent als Windows-Dienst `pc-mini-agent` registriert?
    /// (Auch im gestoppten Zustand; der Dienst startet ab dem Boot ueber den SCM.)
    /// </summary>
    public bool IsMiniServiceInstalled()
    {
        try
        {
            using RegistryKey? key = Registry.LocalMachine.OpenSubKey(MiniServiceRegistryKey, writable: false);
            return key is not null;
        }
        catch
        {
            return false;
        }
    }

    /// <summary>
    /// Laeuft `pc-mini-agent.exe` als Benutzerprozess in der eigenen Sitzung?
    /// Der Dienstprozess laeuft als SYSTEM in Sitzung 0 und ist von hier aus
    /// nicht lesbar (MatchesPath -> false).
    /// </summary>
    public bool IsMiniUserProcessRunning()
    {
        List<Process> processes = FindProcessesByName(MiniExeName, MiniExePath);
        foreach (Process process in processes)
        {
            process.Dispose();
        }

        return processes.Count > 0;
    }

    /// <summary>`GET /mini/ping`; null = keine (brauchbare) Antwort.</summary>
    public async Task<MiniPing?> GetMiniPingAsync()
    {
        using var cts = new CancellationTokenSource(StatusTimeout);
        try
        {
            using HttpResponseMessage response = await _mini.GetAsync("mini/ping", cts.Token)
                .ConfigureAwait(false);
            if (!response.IsSuccessStatusCode)
            {
                return null;
            }

            string body = await response.Content.ReadAsStringAsync(cts.Token).ConfigureAwait(false);
            using JsonDocument document = JsonDocument.Parse(body);
            JsonElement root = document.RootElement;
            bool mainRunning = root.TryGetProperty("main_running", out JsonElement running) &&
                running.ValueKind == JsonValueKind.True;
            // "last_stop_seconds" ist vor dem ersten Stopp null - TryGetInt32
            // wirft bei Null (kein false), deshalb vorher den Typ pruefen.
            int? lastStopSeconds = root.TryGetProperty("last_stop_seconds", out JsonElement stop) &&
                stop.ValueKind == JsonValueKind.Number &&
                stop.TryGetInt32(out int seconds)
                    ? Math.Max(seconds, 0)
                    : null;
            bool lastStopRemote = root.TryGetProperty("last_stop_remote", out JsonElement remote) &&
                remote.ValueKind == JsonValueKind.True;
            return new MiniPing(mainRunning, lastStopSeconds, lastStopRemote);
        }
        catch
        {
            return null;
        }
    }

    /// <summary>
    /// Beendet einen laufenden Mini-Agenten als Benutzerprozess (Fallback ohne
    /// Dienst). Der Windows-Dienst wird hier nie angefasst; er uebernimmt
    /// MiniLan-Aenderungen selbst aus `desktop-settings.json`.
    /// </summary>
    public async Task<bool> StopMiniAsync()
    {
        bool stopped = false;
        foreach (Process process in FindProcessesByName(MiniExeName, MiniExePath))
        {
            using (process)
            {
                try
                {
                    process.Kill();
                    using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(2));
                    try
                    {
                        await process.WaitForExitAsync(cts.Token).ConfigureAwait(false);
                    }
                    catch (OperationCanceledException)
                    {
                        // Prozess endet nicht rechtzeitig; wie bisher ohne Blockade weiter.
                    }

                    stopped = true;
                }
                catch
                {
                    // Prozess endet gerade oder gehoert nicht uns.
                }
            }
        }

        return stopped;
    }

    /// <summary>
    /// Stellt sicher, dass der Mini-Agent erreichbar ist: antwortet er (Dienst
    /// oder Benutzerprozess), ist alles gut. Ist der Dienst installiert, wird
    /// nur dieser gestartet (falls erlaubt), niemals ein zweiter Benutzerprozess.
    /// Ohne Dienst (Dev/Portable) wird `pc-mini-agent.exe` als Benutzerprozess
    /// gestartet; er bleibt danach eigenstaendig am Leben.
    /// </summary>
    public async Task<(bool Ok, string Message)> EnsureMiniAsync()
    {
        if (await IsMiniRunningAsync().ConfigureAwait(false))
        {
            return IsMiniUserProcessRunning()
                ? (true, "Mini-Agent laeuft.")
                : (true, "Mini-Agent-Dienst laeuft.");
        }

        if (IsMiniServiceInstalled())
        {
            // Dienst installiert, antwortet aber nicht: Start versuchen
            // (braucht i. d. R. Adminrechte; scheitert das, bleibt der Dienst aus).
            if (await TryStartMiniServiceAsync().ConfigureAwait(false))
            {
                for (int attempt = 0; attempt < 10; attempt++)
                {
                    await Task.Delay(150).ConfigureAwait(false);
                    if (await IsMiniRunningAsync().ConfigureAwait(false))
                    {
                        return (true, "Mini-Agent-Dienst gestartet.");
                    }
                }
            }

            return (false, "Der Mini-Agent-Dienst ist installiert, antwortet aber nicht.");
        }

        if (MiniExePath is null)
        {
            return (false, $"{MiniExeName} wurde nicht gefunden.");
        }

        try
        {
            var info = new ProcessStartInfo(MiniExePath)
            {
                WorkingDirectory = Path.GetDirectoryName(MiniExePath)!,
                UseShellExecute = false,
                CreateNoWindow = true,
                WindowStyle = ProcessWindowStyle.Hidden,
            };
            Process.Start(info)?.Dispose();

            for (int attempt = 0; attempt < 10; attempt++)
            {
                await Task.Delay(150).ConfigureAwait(false);
                if (await IsMiniRunningAsync().ConfigureAwait(false))
                {
                    return (true, "Mini-Agent gestartet.");
                }
            }

            return (false, $"Mini-Agent antwortet nicht auf Port {MiniPort}.");
        }
        catch (Exception error)
        {
            return (false, $"Mini-Agent konnte nicht starten: {error.Message}");
        }
    }

    /// <summary>`sc start pc-mini-agent` ohne Fenster; false bei Fehler/fehlenden Rechten.</summary>
    private static async Task<bool> TryStartMiniServiceAsync()
    {
        try
        {
            var info = new ProcessStartInfo("sc.exe", $"start {MiniServiceName}")
            {
                UseShellExecute = false,
                CreateNoWindow = true,
                WindowStyle = ProcessWindowStyle.Hidden,
                RedirectStandardOutput = true,
                RedirectStandardError = true,
            };
            using Process? process = Process.Start(info);
            if (process is null)
            {
                return false;
            }

            using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(4));
            try
            {
                await process.WaitForExitAsync(cts.Token).ConfigureAwait(false);
            }
            catch (OperationCanceledException)
            {
                return false;
            }

            return process.HasExited && process.ExitCode == 0;
        }
        catch
        {
            return false;
        }
    }

    /// <summary>
    /// Startet den grossen Agenten ueber den Mini-Agenten. Kein `webui`-Parameter:
    /// der Agent liest seinen gespeicherten Web-UI-Zustand (`webui.json`) selbst,
    /// Service-Start/-Stop schaltet die Web-UI also nicht um.
    /// </summary>
    public Task<(bool Ok, string Message)> StartMainViaMiniAsync(string bindAddress)
    {
        string bind = Uri.EscapeDataString(bindAddress);
        return PostMiniAsync($"mini/start-main?bind={bind}");
    }

    /// <summary>Beendet den grossen Agenten ueber den Mini-Agenten.</summary>
    public Task<(bool Ok, string Message)> StopMainViaMiniAsync() =>
        PostMiniAsync("mini/stop-main");

    private async Task<(bool Ok, string Message)> PostMiniAsync(string path)
    {
        using var cts = new CancellationTokenSource(ActionTimeout);
        try
        {
            using var request = new HttpRequestMessage(HttpMethod.Post, path.TrimStart('/'));
            request.Headers.TryAddWithoutValidation("X-PC-Steuerung", "1");
            using HttpResponseMessage response = await _mini.SendAsync(request, cts.Token)
                .ConfigureAwait(false);
            string body = await response.Content.ReadAsStringAsync(cts.Token).ConfigureAwait(false);
            return response.IsSuccessStatusCode
                ? (true, body)
                : (false, $"HTTP {(int)response.StatusCode}: {body}");
        }
        catch (OperationCanceledException)
        {
            return (false, "Zeitueberschreitung");
        }
        catch (Exception error)
        {
            return (false, error.Message);
        }
    }

    /// <summary>Laeuft `pc-agent.exe` (unabhaengig davon, ob er antwortet)?</summary>
    public bool IsServiceRunning()
    {
        foreach (Process process in FindProcesses())
        {
            process.Dispose();
            return true;
        }

        return false;
    }

    /// <summary>Dienst als Hintergrundprozess starten (kein Konsolenfenster).</summary>
    public (bool Ok, string Message) Start(string bindAddress)
    {
        if (IsServiceRunning())
        {
            return (true, "Der Service laeuft bereits.");
        }

        if (ExePath is null)
        {
            return (false, $"{ExeName} wurde nicht gefunden.");
        }

        try
        {
            var info = new ProcessStartInfo(ExePath)
            {
                WorkingDirectory = Path.GetDirectoryName(ExePath)!,
                UseShellExecute = false,
                CreateNoWindow = true,
                WindowStyle = ProcessWindowStyle.Hidden,
            };
            info.Environment["PC_AGENT_PORT"] = Port.ToString();
            // Bind-Adresse (0.0.0.0 = LAN, 127.0.0.1 = nur PC, oder eigene IP).
            info.Environment["PC_AGENT_BIND"] = bindAddress;
            // Kein PC_AGENT_WEBUI: die Web-UI hat ihren eigenen, gespeicherten
            // Zustand (webui.json im Datenordner) und bleibt beim Service-Start
            // genau so, wie sie zuletzt geschaltet wurde.
            using Process? started = Process.Start(info);
            return started != null
                ? (true, "Service gestartet.")
                : (false, "Der Service konnte nicht gestartet werden.");
        }
        catch (Exception error)
        {
            return (false, $"Start fehlgeschlagen: {error.Message}");
        }
    }

    /// <summary>Alle laufenden `pc-agent.exe` beenden.</summary>
    public async Task<(bool Ok, string Message)> StopAsync()
    {
        List<Process> processes = FindProcesses();
        if (processes.Count == 0)
        {
            return (true, "Der Service war bereits gestoppt.");
        }

        try
        {
            foreach (Process process in processes)
            {
                using (process)
                {
                    process.Kill(entireProcessTree: true);
                    using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(3));
                    try
                    {
                        await process.WaitForExitAsync(cts.Token).ConfigureAwait(false);
                    }
                    catch (OperationCanceledException)
                    {
                        // Prozess endet nicht rechtzeitig; wie bisher ohne Blockade weiter.
                    }
                }
            }

            return (true, "Service gestoppt.");
        }
        catch (Exception error)
        {
            return (false, $"Stopp fehlgeschlagen: {error.Message}");
        }
    }

    /// <summary>Deutsche Bezeichnung des Energieplans (wie in der App).</summary>
    public static string PlanLabel(string plan) => plan switch
    {
        "high" => "Hoechstleistung",
        "balanced" => "Ausbalanciert",
        "saver" => "Energiesparen",
        "anderer" => "Anderer Plan",
        "unbekannt" or "?" or "" => "Unbekannt",
        _ => plan,
    };

    private List<Process> FindProcesses() => FindProcessesByName(ExeName, ExePath);

    private static List<Process> FindProcessesByName(string exeName, string? expectedPath)
    {
        var found = new List<Process>();
        Process[] candidates;
        try
        {
            candidates = Process.GetProcessesByName(Path.GetFileNameWithoutExtension(exeName));
        }
        catch
        {
            return found;
        }

        foreach (Process process in candidates)
        {
            if (MatchesPath(process, expectedPath))
            {
                found.Add(process);
            }
            else
            {
                process.Dispose();
            }
        }

        return found;
    }

    /// <summary>Nur den Dienst dieses Projekts beenden, nicht fremde Prozesse.</summary>
    private static bool MatchesPath(Process process, string? expectedPath)
    {
        if (expectedPath is null)
        {
            // Ohne bekannten eigenen EXE-Pfad keine fremden Prozesse beenden.
            return false;
        }

        try
        {
            string? path = process.MainModule?.FileName;
            return path != null && string.Equals(path, expectedPath, StringComparison.OrdinalIgnoreCase);
        }
        catch
        {
            // Kein Zugriff auf das Modul (z. B. anderer Benutzer): nicht anfassen.
            return false;
        }
    }

    /// <summary>
    /// Sucht eine Agent-EXE: Umgebungsvariable, dann neben der EXE und bis zu
    /// acht Ebenen darueber (Entwicklung: Repo-Wurzel, Installation: {app}).
    /// </summary>
    private static string? ResolveExecutable(string exeName, string environmentVariable)
    {
        string? fromEnvironment = Environment.GetEnvironmentVariable(environmentVariable);
        if (!string.IsNullOrWhiteSpace(fromEnvironment) && File.Exists(fromEnvironment))
        {
            return fromEnvironment;
        }

        var directory = new DirectoryInfo(AppContext.BaseDirectory);
        for (int level = 0; level < 8 && directory != null; level++, directory = directory.Parent)
        {
            string direct = Path.Combine(directory.FullName, exeName);
            if (File.Exists(direct))
            {
                return direct;
            }

            // Entwicklung: die Agenten liegen als Geschwister-Ordner "PC Agent Rust".
            if (directory.Parent != null)
            {
                string sibling = Path.Combine(directory.Parent.FullName, "PC Agent Rust", exeName);
                if (File.Exists(sibling))
                {
                    return sibling;
                }
            }

            string inFolder = Path.Combine(directory.FullName, "PC Agent Rust", exeName);
            if (File.Exists(inFolder))
            {
                return inFolder;
            }

            // dist-Ordner neben der Repo-Wurzel.
            if (directory.Parent != null)
            {
                string dist = Path.Combine(directory.Parent.FullName, "dist", exeName);
                if (File.Exists(dist))
                {
                    return dist;
                }
            }
        }

        return null;
    }
}
