using System.Diagnostics;
using System.Net.Http;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace PcSteuerung.Desktop;

/// <summary>Das neueste GitHub-Release, soweit der Desktop-Updater es braucht.</summary>
internal sealed record GithubRelease(string Tag, string Notes, string DownloadUrl, string? Sha256);

/// <summary>
/// Prueft GitHub Releases nach einem neueren Desktop-Paket, laedt es herunter
/// (mit SHA-256-Pruefung, wenn das Release einen Digest liefert) und ersetzt
/// die laufende EXE ueber ein Hilfs-Batch-Skript. Die Release-API ist per
/// Umgebungsvariable `PC_STEUERUNG_UPDATE_URL` ueberschreibbar (fuer lokale
/// Tests mit einem Fake-Release).
/// </summary>
internal static class GithubReleases
{
    private const string ReleaseApi =
        "https://api.github.com/repos/ege16tan/pc-steuerung/releases/latest";
    private const string ApiUrlVariable = "PC_STEUERUNG_UPDATE_URL";

    private static readonly string[] PreferredAssetNames =
    {
        "PC Steuerung.exe",
        "PC-Steuerung.exe",
        "PC.Steuerung.exe",
    };

    private static readonly Regex VersionedAssetName = new(
        @"^PC[ .-]Steuerung-\d+\.\d+\.\d+\.exe$",
        RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

    private static readonly HttpClient Http = new()
    {
        // Zeitlimits kommen pro Aufruf (Pruefung 15 s, Download ohne Kurzlimit).
        Timeout = Timeout.InfiniteTimeSpan,
    };

    /// <summary>Version der installierten App aus der Assembly (csproj-Version).</summary>
    public static string InstalledVersion =>
        Assembly.GetExecutingAssembly().GetName().Version?.ToString() ?? "0.0.0";

    /// <summary>
    /// Holt das neueste Release und waehlt das Desktop-Paket aus den Assets.
    /// Wirft, wenn das Release kein passendes Paket enthaelt (z. B. nur die APK).
    /// </summary>
    public static async Task<GithubRelease> LatestAsync(CancellationToken ct = default)
    {
        string api = Environment.GetEnvironmentVariable(ApiUrlVariable) is { } overrideUrl &&
            !string.IsNullOrWhiteSpace(overrideUrl)
            ? overrideUrl.Trim()
            : ReleaseApi;

        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromSeconds(15));

        using var request = new HttpRequestMessage(HttpMethod.Get, api);
        request.Headers.TryAddWithoutValidation("Accept", "application/vnd.github+json");
        request.Headers.TryAddWithoutValidation("User-Agent", "PC-Steuerung-Desktop-Updater");

        using HttpResponseMessage response = await Http.SendAsync(request, timeout.Token)
            .ConfigureAwait(false);
        if (!response.IsSuccessStatusCode)
        {
            throw new InvalidOperationException($"GitHub antwortet mit HTTP {(int)response.StatusCode}.");
        }

        string body = await response.Content.ReadAsStringAsync(timeout.Token).ConfigureAwait(false);
        using JsonDocument document = JsonDocument.Parse(body);
        JsonElement root = document.RootElement;

        string tag = root.TryGetProperty("tag_name", out JsonElement tagElement) &&
            tagElement.ValueKind == JsonValueKind.String
            ? tagElement.GetString() ?? throw new InvalidOperationException("Release ohne Tag.")
            : throw new InvalidOperationException("Release ohne Tag.");
        string notes = root.TryGetProperty("body", out JsonElement bodyElement) &&
            bodyElement.ValueKind == JsonValueKind.String
            ? (bodyElement.GetString() ?? string.Empty).Trim()
            : string.Empty;

        if (!root.TryGetProperty("assets", out JsonElement assets) ||
            assets.ValueKind != JsonValueKind.Array)
        {
            throw NoDesktopAsset();
        }

        var candidates = new List<(string Name, string Url, string? Sha256)>();
        foreach (JsonElement asset in assets.EnumerateArray())
        {
            string? name = asset.TryGetProperty("name", out JsonElement nameElement) &&
                nameElement.ValueKind == JsonValueKind.String
                ? nameElement.GetString()
                : null;
            string? url = asset.TryGetProperty("browser_download_url", out JsonElement urlElement) &&
                urlElement.ValueKind == JsonValueKind.String
                ? urlElement.GetString()
                : null;
            if (string.IsNullOrWhiteSpace(name) || string.IsNullOrWhiteSpace(url))
            {
                continue;
            }

            // Installer-Pakete (z. B. PC-Steuerung-Setup-0.16.0.exe) sind kein
            // Roh-EXE-Update und werden nie ausgewaehlt.
            if (name.Contains("Setup", StringComparison.OrdinalIgnoreCase))
            {
                continue;
            }

            string? digest = asset.TryGetProperty("digest", out JsonElement digestElement) &&
                digestElement.ValueKind == JsonValueKind.String
                ? SanitizeDigest(digestElement.GetString())
                : null;
            candidates.Add((name, url, digest));
        }

        (string Name, string Url, string? Sha256)? picked = PickAsset(candidates);
        return picked is null
            ? throw NoDesktopAsset()
            : new GithubRelease(tag, notes, picked.Value.Url, picked.Value.Sha256);
    }

    private static InvalidOperationException NoDesktopAsset() =>
        new("In diesem GitHub-Release fehlt ein Desktop-Update-Paket (PC Steuerung.exe).");

    private static (string Name, string Url, string? Sha256)? PickAsset(
        List<(string Name, string Url, string? Sha256)> candidates)
    {
        foreach (string preferred in PreferredAssetNames)
        {
            foreach (var candidate in candidates)
            {
                if (string.Equals(candidate.Name, preferred, StringComparison.OrdinalIgnoreCase))
                {
                    return candidate;
                }
            }
        }

        foreach (var candidate in candidates)
        {
            if (VersionedAssetName.IsMatch(candidate.Name))
            {
                return candidate;
            }
        }

        return null;
    }

    private static string? SanitizeDigest(string? digest)
    {
        if (string.IsNullOrWhiteSpace(digest))
        {
            return null;
        }

        string value = digest.Trim();
        if (value.StartsWith("sha256:", StringComparison.OrdinalIgnoreCase))
        {
            value = value["sha256:".Length..];
        }

        return value.Length == 64 && value.All(Uri.IsHexDigit) ? value : null;
    }

    /// <summary>True, wenn `remote` neuer ist als `installed` (Android-Vergleich).</summary>
    public static bool IsNewer(string remote, string installed) =>
        CompareVersions(remote, installed) > 0;

    // Port von compareVersions aus der Android-App (AppUpdater.kt).
    private static int CompareVersions(string first, string second)
    {
        (List<int> A, bool StableA) = Parts(first);
        (List<int> B, bool StableB) = Parts(second);
        for (int index = 0; index < Math.Max(A.Count, B.Count); index++)
        {
            int delta = (index < A.Count ? A[index] : 0).CompareTo(index < B.Count ? B[index] : 0);
            if (delta != 0)
            {
                return delta;
            }
        }

        return StableA.CompareTo(StableB);
    }

    private static (List<int> Numbers, bool Stable) Parts(string value)
    {
        string clean = value.Trim();
        if (clean.StartsWith("v", StringComparison.OrdinalIgnoreCase))
        {
            clean = clean[1..];
        }

        string core = clean.Split('-')[0];
        List<int> numbers = core.Split('.')
            .Select(part => int.TryParse(part, out int number) ? number : 0)
            .ToList();
        return (numbers, !clean.Contains('-'));
    }

    /// <summary>
    /// Laedt das Release-Paket nach `targetPath`, ermittelt die SHA-256-Summe
    /// waehrend des Downloads und prueft sie (wenn ein Digest vorliegt).
    /// Meldet den Fortschritt in Prozent (-1, wenn die Gesamtgroesse unbekannt ist).
    /// </summary>
    public static async Task<string> DownloadAsync(
        GithubRelease release,
        string targetPath,
        IProgress<int>? onProgress = null,
        CancellationToken ct = default)
    {
        string? directory = Path.GetDirectoryName(targetPath);
        if (!string.IsNullOrWhiteSpace(directory))
        {
            Directory.CreateDirectory(directory);
        }

        try
        {
            using var request = new HttpRequestMessage(HttpMethod.Get, release.DownloadUrl);
            request.Headers.TryAddWithoutValidation("Accept", "application/octet-stream");
            request.Headers.TryAddWithoutValidation("User-Agent", "PC-Steuerung-Desktop-Updater");

            using HttpResponseMessage response = await Http.SendAsync(
                request, HttpCompletionOption.ResponseHeadersRead, ct).ConfigureAwait(false);
            if (!response.IsSuccessStatusCode)
            {
                throw new InvalidOperationException(
                    $"Download fehlgeschlagen (HTTP {(int)response.StatusCode}).");
            }

            long total = response.Content.Headers.ContentLength ?? -1;
            using SHA256 sha = SHA256.Create();
            long received = 0;
            int lastPercent = int.MinValue;
            byte[] buffer = new byte[81920];

            await using (Stream input = await response.Content.ReadAsStreamAsync(ct).ConfigureAwait(false))
            await using (var output = new FileStream(
                targetPath, FileMode.Create, FileAccess.Write, FileShare.None,
                bufferSize: 81920, useAsync: true))
            {
                int count;
                while ((count = await input.ReadAsync(buffer, ct).ConfigureAwait(false)) > 0)
                {
                    await output.WriteAsync(buffer.AsMemory(0, count), ct).ConfigureAwait(false);
                    sha.TransformBlock(buffer, 0, count, buffer, 0);
                    received += count;

                    int percent = total > 0
                        ? (int)Math.Min(100, received * 100 / total)
                        : -1;
                    if (percent != lastPercent)
                    {
                        lastPercent = percent;
                        onProgress?.Report(percent);
                    }
                }
            }

            sha.TransformFinalBlock(Array.Empty<byte>(), 0, 0);
            string actualHash = Convert.ToHexString(sha.Hash!).ToLowerInvariant();

            if (received == 0 || !HasPeSignature(targetPath))
            {
                throw new InvalidOperationException("Die heruntergeladene Datei ist keine gueltige EXE.");
            }

            if (release.Sha256 is not null &&
                !actualHash.Equals(release.Sha256, StringComparison.OrdinalIgnoreCase))
            {
                throw new InvalidOperationException(
                    "Die Pruefsumme der Update-Datei stimmt nicht mit GitHub ueberein.");
            }

            onProgress?.Report(100);
            return targetPath;
        }
        catch
        {
            TryDelete(targetPath);
            throw;
        }
    }

    private static bool HasPeSignature(string path)
    {
        try
        {
            using var stream = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.Read);
            return stream.Length >= 2 && stream.ReadByte() == 'M' && stream.ReadByte() == 'Z';
        }
        catch
        {
            return false;
        }
    }

    /// <summary>
    /// Startet ein Hilfs-Batch-Skript, das die heruntergeladene EXE ueber die
    /// laufende App kopiert (mit Wiederholungen, bis die alte Version beendet
    /// ist und die Datei frei wird), die App danach neu startet und sich
    /// selbst loescht. Der Aufrufer beendet die App direkt danach.
    /// </summary>
    public static void InstallAndRestart(string downloadedFile)
    {
        string target = Environment.ProcessPath
            ?? Path.Combine(AppContext.BaseDirectory, "PC Steuerung.exe");
        if (string.Equals(
                Path.GetFullPath(downloadedFile), Path.GetFullPath(target),
                StringComparison.OrdinalIgnoreCase))
        {
            throw new InvalidOperationException(
                "Download und installierte EXE sind dieselbe Datei.");
        }

        string tempDirectory = Path.GetTempPath();
        string batPath = Path.Combine(tempDirectory, "pc-steuerung-update.bat");
        string logPath = Path.Combine(tempDirectory, "pc-steuerung-update.log");

        string[] lines =
        {
            "@echo off",
            "setlocal",
            $"set \"SRC={EscapeForBatch(downloadedFile)}\"",
            $"set \"DST={EscapeForBatch(target)}\"",
            $"set \"LOG={EscapeForBatch(logPath)}\"",
            "echo [%date% %time%] Update startet.> \"%LOG%\"",
            "set \"TRY=0\"",
            ":retry",
            "copy /y \"%SRC%\" \"%DST%\" >> \"%LOG%\" 2>&1 && goto :copied",
            // ping statt timeout: timeout braucht eine Konsole und scheitert
            // im versteckten cmd-Fenster (CreateNoWindow).
            "ping -n 2 127.0.0.1 >nul",
            "set /a TRY+=1",
            "if %TRY% LSS 20 goto :retry",
            "echo [%date% %time%] Kopieren fehlgeschlagen - alte Version wird gestartet.>> \"%LOG%\"",
            "goto :launch",
            ":copied",
            "echo [%date% %time%] Neue EXE kopiert.>> \"%LOG%\"",
            "del /f /q \"%SRC%\" >> \"%LOG%\" 2>&1",
            ":launch",
            "ping -n 3 127.0.0.1 >nul",
            "start \"\" \"%DST%\"",
            "(goto) 2>nul & del /f /q \"%~f0\"",
        };

        // Encoding.Default (ANSI/Codepage), damit Umlaute in Pfaden cmd gut liest.
        File.WriteAllText(batPath, string.Join("\r\n", lines) + "\r\n", Encoding.Default);

        var info = new ProcessStartInfo("cmd.exe", "/c \"" + batPath + "\"")
        {
            UseShellExecute = false,
            CreateNoWindow = true,
            WindowStyle = ProcessWindowStyle.Hidden,
            WorkingDirectory = Path.GetDirectoryName(target) ?? tempDirectory,
        };
        using Process? process = Process.Start(info);
        if (process is null)
        {
            throw new InvalidOperationException("Update-Hilfsprogramm konnte nicht gestartet werden.");
        }
    }

    private static string EscapeForBatch(string path) => path.Replace("%", "%%");

    private static void TryDelete(string path)
    {
        try
        {
            if (File.Exists(path))
            {
                File.Delete(path);
            }
        }
        catch
        {
            // Aufraeumen ist nicht kritisch.
        }
    }
}
