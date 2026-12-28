// pc-sensors: liest Luefterdrehzahlen und Temperaturen ueber
// LibreHardwareMonitor und schreibt sie als JSON-Zeilen nach stdout.
//
// Laeuft als dauerhafter Kindprozess des Mini-Agenten (Dienst, LocalSystem):
// Computer wird einmal geoeffnet, danach alle 2 s aktualisiert. Nur so sind
// CPU-/Mainboard-Sensoren erhoeht lesbar, ohne bei jeder Abfrage neu zu starten.
// `--once` liefert genau eine Zeile und beendet sich (Tests/Diagnose).
//
// Zeilenformat:
//   {"fans":[{"name":"Mainboard Fan #2","value":1672.9}],
//    "temperatures":[{"name":"CPU Package","value":49.0},...]}
//   {"error":"..."}   (bei Fehlern)
//
// Es werden nur echte Sensorwerte ausgegeben, nie Schaetzwerte.

using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using LibreHardwareMonitor.Hardware;

namespace PcSensors;

internal sealed class UpdateVisitor : IVisitor
{
    public void VisitComputer(IComputer computer) => computer.Traverse(this);

    public void VisitHardware(IHardware hardware)
    {
        hardware.Update();
        foreach (var sub in hardware.SubHardware)
        {
            sub.Accept(this);
        }
    }

    public void VisitSensor(ISensor sensor) { }

    public void VisitParameter(IParameter parameter) { }
}

internal sealed record SensorEntry(
    [property: JsonPropertyName("name")] string Name,
    [property: JsonPropertyName("value")] double Value);

internal sealed record SensorPayload(
    [property: JsonPropertyName("fans")] List<SensorEntry> Fans,
    [property: JsonPropertyName("temperatures")] List<SensorEntry> Temperatures,
    [property: JsonPropertyName("error")] string? Error = null);

internal static class Program
{
    private const int IntervalMs = 2000;
    // Dauerhafte Hardware-Fehler: beenden, damit der Mini-Agent neu startet.
    private const int MaxConsecutiveErrors = 5;

    private static readonly JsonSerializerOptions JsonOptions = new()
    {
        DefaultIgnoreCondition = JsonIgnoreCondition.WhenWritingNull,
    };

    private static readonly HashSet<string> GpuTemperatureNames = new(StringComparer.OrdinalIgnoreCase)
    {
        "GPU Core",
        "GPU Hot Spot",
        "GPU Memory Junction",
    };

    private static int Main(string[] args)
    {
        try
        {
            Console.OutputEncoding = new UTF8Encoding(false);
        }
        catch
        {
            // Ohne Konsole (Dienst/Pipe) nicht relevant.
        }
        var once = args.Any(a => string.Equals(a, "--once", StringComparison.OrdinalIgnoreCase));
        return once ? RunOnce() : RunLoop();
    }

    private static Computer OpenComputer()
    {
        var computer = new Computer
        {
            IsCpuEnabled = true,
            IsGpuEnabled = true,
            IsMemoryEnabled = true,
            IsMotherboardEnabled = true,
            IsControllerEnabled = true,
            IsStorageEnabled = true,
        };
        computer.Open();
        return computer;
    }

    private static int RunOnce()
    {
        Computer? computer = null;
        try
        {
            computer = OpenComputer();
            computer.Accept(new UpdateVisitor());
            Emit(BuildPayload(computer));
            return 0;
        }
        catch (Exception ex)
        {
            Emit(ErrorPayload(ShortError(ex)));
            return 1;
        }
        finally
        {
            try { computer?.Close(); } catch { }
        }
    }

    private static int RunLoop()
    {
        Computer computer;
        try
        {
            computer = OpenComputer();
        }
        catch (Exception ex)
        {
            Emit(ErrorPayload(ShortError(ex)));
            return 1;
        }

        var visitor = new UpdateVisitor();
        var consecutiveErrors = 0;
        try
        {
            while (true)
            {
                SensorPayload payload;
                try
                {
                    computer.Accept(visitor);
                    payload = BuildPayload(computer);
                    consecutiveErrors = 0;
                }
                catch (Exception ex)
                {
                    consecutiveErrors++;
                    payload = ErrorPayload(ShortError(ex));
                    if (consecutiveErrors >= MaxConsecutiveErrors)
                    {
                        Emit(payload);
                        return 1;
                    }
                }
                // Schreibfehler = Elternprozess weg -> still beenden.
                if (!Emit(payload))
                {
                    return 0;
                }
                Thread.Sleep(IntervalMs);
            }
        }
        finally
        {
            try { computer.Close(); } catch { }
        }
    }

    private static bool Emit(SensorPayload payload)
    {
        try
        {
            Console.Out.WriteLine(JsonSerializer.Serialize(payload, JsonOptions));
            Console.Out.Flush();
            return true;
        }
        catch (IOException)
        {
            return false;
        }
        catch (ObjectDisposedException)
        {
            return false;
        }
    }

    private static SensorPayload ErrorPayload(string message) =>
        new(new List<SensorEntry>(), new List<SensorEntry>(), message);

    private static SensorPayload BuildPayload(IComputer computer)
    {
        var fans = new List<SensorEntry>();
        var temperatures = new List<SensorEntry>();
        var fanNames = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        var tempNames = new HashSet<string>(StringComparer.OrdinalIgnoreCase);

        var hardware = computer.Hardware.OrderBy(h => Priority(h.HardwareType)).ToList();
        foreach (var hw in hardware)
        {
            switch (hw.HardwareType)
            {
                case HardwareType.Cpu:
                    AddCpuTemperatures(hw, temperatures, tempNames);
                    break;

                case HardwareType.GpuNvidia:
                case HardwareType.GpuAmd:
                case HardwareType.GpuIntel:
                    AddGpuSensors(hw, fans, fanNames, temperatures, tempNames);
                    break;

                case HardwareType.Motherboard:
                    AddBoardSensors(hw, fans, fanNames, temperatures, tempNames);
                    foreach (var sub in hw.SubHardware)
                    {
                        AddBoardSensors(sub, fans, fanNames, temperatures, tempNames);
                    }
                    break;

                case HardwareType.Memory:
                    foreach (var sensor in hw.Sensors)
                    {
                        if (sensor.SensorType == SensorType.Temperature && ValidTemp(sensor.Value))
                        {
                            AddTemp(temperatures, tempNames, "RAM " + Clean(sensor.Name), sensor.Value!.Value);
                        }
                    }
                    break;

                case HardwareType.Storage:
                    AddStorageTemperatures(hw, temperatures, tempNames);
                    break;

                default:
                    // Weitere Hardware (z. B. Kuehler/AIO): nur echte Luefterwerte.
                    foreach (var sensor in hw.Sensors)
                    {
                        if (sensor.SensorType == SensorType.Fan && ValidFan(sensor.Value))
                        {
                            var name = Clean(hw.Name) + " " + Clean(sensor.Name);
                            AddFan(fans, fanNames, name.Trim(), sensor.Value!.Value);
                        }
                    }
                    break;
            }
        }

        return new SensorPayload(fans, temperatures);
    }

    /// CPU: Package bevorzugen, sonst Core Max/Average, sonst die einzelnen Kerne.
    private static void AddCpuTemperatures(IHardware cpu, List<SensorEntry> temps, HashSet<string> names)
    {
        var candidates = cpu.Sensors
            .Where(s => s.SensorType == SensorType.Temperature && ValidTemp(s.Value))
            .ToList();
        if (candidates.Count == 0)
        {
            return;
        }

        void Add(string name, ISensor sensor) =>
            AddTemp(temps, names, name, sensor.Value!.Value);

        var package = candidates.FirstOrDefault(s => s.Name.Equals("CPU Package", StringComparison.OrdinalIgnoreCase));
        if (package != null)
        {
            Add("CPU Package", package);
            return;
        }
        var coreMax = candidates.FirstOrDefault(s => s.Name.Equals("Core Max", StringComparison.OrdinalIgnoreCase));
        if (coreMax != null)
        {
            Add("CPU Core Max", coreMax);
            return;
        }
        var coreAvg = candidates.FirstOrDefault(s => s.Name.Equals("Core Average", StringComparison.OrdinalIgnoreCase));
        if (coreAvg != null)
        {
            Add("CPU Core Average", coreAvg);
            return;
        }
        foreach (var sensor in candidates)
        {
            if (sensor.Name.Contains("TjMax", StringComparison.OrdinalIgnoreCase))
            {
                continue;
            }
            var name = Clean(sensor.Name);
            if (!name.StartsWith("CPU", StringComparison.OrdinalIgnoreCase))
            {
                name = "CPU " + name;
            }
            Add(name, sensor);
        }
    }

    private static void AddGpuSensors(
        IHardware gpu,
        List<SensorEntry> fans,
        HashSet<string> fanNames,
        List<SensorEntry> temps,
        HashSet<string> tempNames)
    {
        var addedTemp = false;
        ISensor? firstFallback = null;
        foreach (var sensor in gpu.Sensors)
        {
            if (sensor.SensorType == SensorType.Temperature && ValidTemp(sensor.Value))
            {
                if (GpuTemperatureNames.Contains(sensor.Name))
                {
                    AddTemp(temps, tempNames, Clean(sensor.Name), sensor.Value!.Value);
                    addedTemp = true;
                }
                else if (firstFallback == null
                    && !sensor.Name.Contains("Limit", StringComparison.OrdinalIgnoreCase))
                {
                    firstFallback = sensor;
                }
            }
            else if (sensor.SensorType == SensorType.Fan && ValidFan(sensor.Value))
            {
                var name = sensor.Name.Equals("GPU", StringComparison.OrdinalIgnoreCase)
                    ? "GPU Fan"
                    : "GPU " + Clean(sensor.Name);
                AddFan(fans, fanNames, name, sensor.Value!.Value);
            }
        }
        if (!addedTemp && firstFallback != null)
        {
            // Andere Treiber benennen den Kern anders: ersten echten Temperaturwert nehmen.
            var name = Clean(firstFallback.Name);
            if (!name.StartsWith("GPU", StringComparison.OrdinalIgnoreCase))
            {
                name = "GPU " + name;
            }
            AddTemp(temps, tempNames, name, firstFallback.Value!.Value);
        }
    }

    /// Mainboard/SuperIO: alle Temperatur- und Lueftersensoren mit Praefix "Mainboard".
    private static void AddBoardSensors(
        IHardware board,
        List<SensorEntry> fans,
        HashSet<string> fanNames,
        List<SensorEntry> temps,
        HashSet<string> tempNames)
    {
        foreach (var sensor in board.Sensors)
        {
            if (sensor.SensorType == SensorType.Temperature && ValidTemp(sensor.Value))
            {
                AddTemp(temps, tempNames, "Mainboard " + Clean(sensor.Name), sensor.Value!.Value);
            }
            else if (sensor.SensorType == SensorType.Fan && ValidFan(sensor.Value))
            {
                AddFan(fans, fanNames, "Mainboard " + Clean(sensor.Name), sensor.Value!.Value);
            }
        }
    }

    private static void AddStorageTemperatures(IHardware drive, List<SensorEntry> temps, HashSet<string> names)
    {
        var label = Clean(drive.Name);
        if (label.Length == 0)
        {
            label = "Datentraeger";
        }
        foreach (var sensor in drive.Sensors)
        {
            if (sensor.SensorType != SensorType.Temperature || !ValidTemp(sensor.Value))
            {
                continue;
            }
            var name = sensor.Name.Equals("Temperature", StringComparison.OrdinalIgnoreCase)
                ? label
                : label + " " + Clean(sensor.Name);
            AddTemp(temps, names, name, sensor.Value!.Value);
        }
    }

    private static int Priority(HardwareType type) => type switch
    {
        HardwareType.Cpu => 0,
        HardwareType.GpuNvidia or HardwareType.GpuAmd or HardwareType.GpuIntel => 1,
        HardwareType.Motherboard => 2,
        HardwareType.Memory => 3,
        HardwareType.Storage => 4,
        _ => 5,
    };

    private static bool ValidTemp(float? value) =>
        value.HasValue && float.IsFinite(value.Value) && value.Value > 0f && value.Value < 150f;

    private static bool ValidFan(float? value) =>
        value.HasValue && float.IsFinite(value.Value) && value.Value > 0f && value.Value < 100000f;

    private static string Clean(string? name) => (name ?? string.Empty).Trim();

    private static string Unique(HashSet<string> names, string wanted)
    {
        if (names.Add(wanted))
        {
            return wanted;
        }
        for (var i = 2; i < 100; i++)
        {
            var candidate = wanted + " (" + i + ")";
            if (names.Add(candidate))
            {
                return candidate;
            }
        }
        return wanted;
    }

    private static void AddTemp(List<SensorEntry> list, HashSet<string> names, string name, double value)
    {
        list.Add(new SensorEntry(Unique(names, name), Math.Round(value, 1, MidpointRounding.AwayFromZero)));
    }

    private static void AddFan(List<SensorEntry> list, HashSet<string> names, string name, double value)
    {
        var entry = new SensorEntry(Unique(names, name), Math.Round(value, 1, MidpointRounding.AwayFromZero));
        list.Add(entry);
    }

    private static string ShortError(Exception ex)
    {
        var text = ex.Message.Replace('\r', ' ').Replace('\n', ' ').Trim();
        if (text.Length > 200)
        {
            text = text[..200];
        }
        return text.Length == 0 ? ex.GetType().Name : text;
    }
}
