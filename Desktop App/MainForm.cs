using System.Diagnostics;
using System.Drawing;
using System.Net;
using System.Threading;
using System.Windows.Forms;

namespace PcSteuerung.Desktop;

/// <summary>
/// Hauptfenster der App: Status, Service starten/stoppen, ein kombinierter
/// Herunterfahren/Abbrechen-Knopf, Ruhezustand, Web-UI, Beenden.
/// Schliessen (X) versteckt nur ins Tray; beendet wird ueber "Beenden".
/// </summary>
internal sealed class MainForm : Form
{
    private const int ShutdownDelaySeconds = 60;

    /// <summary>So lange darf ein frisch gestarteter Dienst still sein (gelb).</summary>
    private const int StartGraceSeconds = 20;

    private static readonly Color DotRunning = Color.FromArgb(46, 204, 113);
    private static readonly Color DotStarting = Color.FromArgb(245, 158, 11);
    private static readonly Color DotStopped = Color.FromArgb(145, 153, 166);
    private static readonly Color DotError = Color.FromArgb(231, 76, 60);

    private enum ServiceState { Starting, Running, Stopped, Error }

    private readonly AgentController _agent = new();
    private readonly DesktopSettings _settings = DesktopSettings.Load();
    private readonly EventWaitHandle _activation;
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 2000 };
    private readonly NotifyIcon _tray;

    private readonly Panel _dot = new() { Size = new Size(16, 16), Margin = new Padding(0, 5, 12, 0) };
    private readonly Label _statusTitle = new()
    {
        AutoSize = true,
        Font = new Font("Segoe UI", 13F, FontStyle.Bold),
    };
    private readonly Label _statusDetail = new()
    {
        AutoSize = true,
        MaximumSize = new Size(360, 0),
        Margin = new Padding(0, 4, 0, 0),
        ForeColor = SystemColors.GrayText,
    };

    private readonly Button _btnUpdate = NewButton("Update installieren");
    private TableLayoutPanel? _toolsLayout;
    private readonly Button _btnStart = NewButton("Service starten");
    private readonly Button _btnStop = NewButton("Service stoppen");
    private readonly Button _btnShutdown = NewButton("PC herunterfahren (60 s)", 38);
    private readonly Button _btnHibernate = NewButton("Ruhezustand", 38);
    private readonly Button _btnCleanMem = NewButton("RAM bereinigen", 38);
    private readonly Button _btnWeb = NewButton("Web-UI im Browser oeffnen");
    private readonly Button _btnRefresh = NewButton("Status aktualisieren");
    private readonly Button _btnExit = NewButton("Beenden");
    private readonly CheckBox _chkAutoStart = new()
    {
        Text = "Service automatisch starten (Watchdog)",
        AutoSize = true,
        Margin = new Padding(0, 4, 0, 2),
    };

    private readonly ComboBox _cmbBind = new()
    {
        DropDownStyle = ComboBoxStyle.DropDownList,
        Width = 220,
        Margin = new Padding(0, 2, 8, 2),
    };
    private readonly TextBox _txtBindCustom = new()
    {
        Width = 220,
        PlaceholderText = "z. B. 192.168.1.50",
        Margin = new Padding(0, 2, 8, 2),
    };
    private readonly Button _btnSaveBind = NewButton("Bind-Adresse speichern");

    private readonly Button _btnToggleWebUi = NewButton("Web-UI ausschalten");
    private readonly Label _webUiState = new()
    {
        AutoSize = true,
        ForeColor = SystemColors.GrayText,
        Text = "Web-UI: wird geprueft ...",
    };

    private readonly CheckBox _chkMiniAutoStart = new()
    {
        Text = "Mini-Agent mit Windows starten (Anmeldung)",
        AutoSize = true,
        Margin = new Padding(0, 4, 0, 2),
    };
    private readonly CheckBox _chkMiniLan = new()
    {
        Text = "Mini-Agent im LAN erreichbar (Port 8001)",
        AutoSize = true,
        Margin = new Padding(0, 4, 0, 2),
    };
    private readonly Label _miniLanHint = new()
    {
        AutoSize = true,
        MaximumSize = new Size(360, 0),
        ForeColor = SystemColors.GrayText,
        Text = "Fuer Handy/Android: Admin-Zugangsdaten in der Web-UI anlegen; " +
            "Windows-Firewall beim ersten Mal bestaetigen. Aendern startet nur den Mini-Agenten neu.",
    };
    private readonly Label _miniState = new()
    {
        AutoSize = true,
        ForeColor = SystemColors.GrayText,
        Text = "Mini-Agent: wird geprueft ...",
    };
    private readonly Button _btnEnsureMini = NewButton("Mini-Agent starten");

    private readonly CheckBox _chkServiceAutoStart = new()
    {
        Text = "Service mit Windows starten (Anmeldung)",
        AutoSize = true,
        Margin = new Padding(0, 4, 0, 2),
    };
    private readonly Label _autoStartHint = new()
    {
        AutoSize = true,
        MaximumSize = new Size(360, 0),
        ForeColor = SystemColors.GrayText,
        Text = "Der Mini-Agent laeuft weiter und startet/stoppt den Service auf Anforderung " +
            "(z. B. vom Handy). Ein bewusst gestoppter Service bleibt bis zum naechsten Anmelden aus.",
    };

    private readonly ToolStripMenuItem _trayStatus = new("Status wird geprueft ...") { Enabled = false };
    private readonly ToolStripMenuItem _trayStart = new("Service starten");
    private readonly ToolStripMenuItem _trayStop = new("Service stoppen");
    private readonly ToolStripMenuItem _trayWebUi = new("Web-UI ausschalten");

    private ServiceState _state = ServiceState.Stopped;
    private Color _dotColor = DotStopped;
    private bool _processRunning;
    private bool _webUiEnabled = true;
    private bool _miniRunning;
    private int _pendingSeconds;
    private DateTime _startingSince;
    private DateTime _lastAutoStart = DateTime.MinValue;
    private DateTime _lastMiniStart = DateTime.MinValue;
    private bool _stopRequested;
    private bool _polling;
    private bool _exitRequested;
    private bool _trayHintShown;
    private bool _updatingMiniAutoStart;
    private bool _externalStopDetected;
    private GithubRelease? _updateRelease;
    private bool _updateAvailable;
    private bool _updateBusy;
    private bool _updateCheckStarted;

    public MainForm(EventWaitHandle activation)
    {
        _activation = activation;
        Text = "PC Steuerung";
        Icon = Icons.App;
        StartPosition = FormStartPosition.CenterScreen;
        ClientSize = new Size(440, 800);
        MinimumSize = new Size(460, 820);
        Font = new Font("Segoe UI", 9F);

        _dot.Paint += (_, e) =>
        {
            e.Graphics.SmoothingMode = System.Drawing.Drawing2D.SmoothingMode.AntiAlias;
            using var brush = new SolidBrush(_dotColor);
            e.Graphics.FillEllipse(brush, 1, 1, 13, 13);
        };

        _btnShutdown.Font = new Font("Segoe UI", 10F, FontStyle.Bold);

        Controls.Add(BuildLayout());

        _tray = new NotifyIcon
        {
            Icon = Icons.Stopped,
            Text = "PC Steuerung",
            Visible = true,
            ContextMenuStrip = CreateTrayMenu(),
        };
        _tray.MouseClick += (_, e) =>
        {
            if (e.Button == MouseButtons.Left)
            {
                ShowWindow();
            }
        };
        _tray.DoubleClick += (_, _) => ShowWindow();

        _btnUpdate.Click += OnUpdateClick;
        _btnStart.Click += OnStartService;
        _btnStop.Click += OnStopService;
        _btnShutdown.Click += OnShutdownClick;
        _btnHibernate.Click += OnHibernate;
        _btnCleanMem.Click += OnCleanMemory;
        _btnWeb.Click += (_, _) => OpenWebUi();
        _btnRefresh.Click += async (_, _) => await PollAsync();
        _btnExit.Click += (_, _) => ExitApp();
        _trayStart.Click += OnStartService;
        _trayStop.Click += OnStopService;
        _chkAutoStart.Checked = _settings.AutoStart;
        _chkAutoStart.CheckedChanged += (_, _) =>
        {
            _settings.AutoStart = _chkAutoStart.Checked;
            _settings.Save();
            _lastAutoStart = DateTime.MinValue;
        };

        _cmbBind.Items.AddRange(new object[]
        {
            "0.0.0.0 (LAN)",
            "127.0.0.1 (nur PC)",
            "Eigene IP ...",
        });
        LoadBindControls();
        _cmbBind.SelectedIndexChanged += (_, _) => UpdateBindControls();
        _btnSaveBind.Click += OnSaveBind;

        _btnToggleWebUi.Click += async (_, _) => await ToggleWebUiAsync();
        _trayWebUi.Click += async (_, _) => await ToggleWebUiAsync();
        _btnEnsureMini.Click += async (_, _) => await EnsureMiniAgentAsync(showMessage: true);
        _webUiEnabled = _settings.WebUiEnabled;
        _agent.SetServiceHost(_settings.BindAddress);
        _chkMiniAutoStart.Checked = WindowsAutoStart.IsEnabled();
        _settings.MiniAgentAutoStart = _chkMiniAutoStart.Checked;
        _chkMiniAutoStart.CheckedChanged += (_, _) => OnMiniAutoStartChanged();

        _chkMiniLan.Checked = _settings.MiniLan;
        _chkMiniLan.CheckedChanged += async (_, _) => await OnMiniLanChangedAsync();

        _chkServiceAutoStart.Checked = _settings.ServiceAutoStart;
        _chkServiceAutoStart.CheckedChanged += (_, _) => OnServiceAutoStartChanged();
        // Service-Autostart braucht den Mini-Agenten: der startet den Service
        // beim eigenen Anmelden einmalig im Echtbetrieb. Fehlenden Eintrag
        // selbstheilend nachtragen.
        if (_settings.ServiceAutoStart && _agent.MiniExeFound && !WindowsAutoStart.IsEnabled())
        {
            if (WindowsAutoStart.SetEnabled(true, _agent.MiniExePath))
            {
                _updatingMiniAutoStart = true;
                _chkMiniAutoStart.Checked = true;
                _updatingMiniAutoStart = false;
                _settings.MiniAgentAutoStart = true;
                _settings.Save();
            }
        }

        _timer.Tick += async (_, _) => await PollAsync();
        _timer.Start();

        // Zweiter Start der App holt dieses Fenster nach vorn.
        ThreadPool.RegisterWaitForSingleObject(
            _activation,
            (_, _) =>
            {
                if (IsDisposed)
                {
                    return;
                }

                try
                {
                    BeginInvoke(ShowWindow);
                }
                catch (InvalidOperationException)
                {
                    // Fenster wird gerade entsorgt.
                }
            },
            null,
            Timeout.Infinite,
            executeOnlyOnce: false);

        UpdateControls();
    }

    // -----------------------------------------------------------------------
    // Layout
    // -----------------------------------------------------------------------

    private Control BuildLayout()
    {
        var root = new TableLayoutPanel
        {
            Dock = DockStyle.Fill,
            ColumnCount = 1,
            RowCount = 10,
            Padding = new Padding(16, 14, 16, 10),
        };
        root.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        for (int row = 0; row < 8; row++)
        {
            root.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        }

        root.RowStyles.Add(new RowStyle(SizeType.Percent, 100));
        root.RowStyles.Add(new RowStyle(SizeType.AutoSize));

        root.Controls.Add(BuildStatusCard(), 0, 0);
        root.Controls.Add(BuildServiceGroup(), 0, 1);
        root.Controls.Add(BuildWebUiGroup(), 0, 2);
        root.Controls.Add(BuildMiniGroup(), 0, 3);
        root.Controls.Add(BuildAutoStartGroup(), 0, 4);
        root.Controls.Add(BuildBindGroup(), 0, 5);
        root.Controls.Add(BuildPcGroup(), 0, 6);
        root.Controls.Add(BuildToolsPanel(), 0, 7);
        root.Controls.Add(new Panel { Dock = DockStyle.Fill }, 0, 8);
        root.Controls.Add(new Label
        {
            AutoSize = true,
            Margin = new Padding(0, 6, 0, 0),
            ForeColor = SystemColors.GrayText,
            Text = "Service = pc-agent.exe  \u00b7  Mini = pc-mini-agent.exe  \u00b7  Web-UI getrennt schaltbar",
        }, 0, 9);

        return root;
    }

    private Control BuildStatusCard()
    {
        var card = new TableLayoutPanel
        {
            ColumnCount = 2,
            RowCount = 1,
            AutoSize = true,
            Dock = DockStyle.Top,
            Margin = new Padding(0, 0, 0, 16),
        };
        card.ColumnStyles.Add(new ColumnStyle(SizeType.AutoSize));
        card.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));

        _dot.Anchor = AnchorStyles.Top | AnchorStyles.Left;
        card.Controls.Add(_dot, 0, 0);

        var text = new FlowLayoutPanel
        {
            FlowDirection = FlowDirection.TopDown,
            AutoSize = true,
            WrapContents = false,
            Margin = new Padding(0),
        };
        text.Controls.Add(_statusTitle);
        text.Controls.Add(_statusDetail);
        card.Controls.Add(text, 1, 0);
        return card;
    }

    private Control BuildServiceGroup()
    {
        var box = NewGroup("Service (pc-agent.exe)");
        var layout = NewGroupLayout();
        AddRow(layout, _btnStart);
        AddRow(layout, _btnStop);
        AddRow(layout, _chkAutoStart, 0);
        box.Controls.Add(layout);
        return box;
    }

    private Control BuildWebUiGroup()
    {
        var box = NewGroup("Web-UI (getrennt vom Service)");
        var layout = NewGroupLayout();
        AddRow(layout, _webUiState);
        AddRow(layout, _btnToggleWebUi, 0);
        box.Controls.Add(layout);
        return box;
    }

    private Control BuildMiniGroup()
    {
        var box = NewGroup("Mini-Agent (immer an)");
        var layout = NewGroupLayout();
        AddRow(layout, _miniState);
        AddRow(layout, _btnEnsureMini);
        AddRow(layout, _chkMiniAutoStart);
        AddRow(layout, _chkMiniLan);
        AddRow(layout, _miniLanHint, 0);
        box.Controls.Add(layout);
        return box;
    }

    private Control BuildAutoStartGroup()
    {
        var box = NewGroup("Autostart (Windows-Anmeldung)");
        var layout = NewGroupLayout();
        AddRow(layout, _chkServiceAutoStart);
        AddRow(layout, _autoStartHint, 0);
        box.Controls.Add(layout);
        return box;
    }

    private Control BuildBindGroup()
    {
        var box = NewGroup("Bind-Adresse");
        var layout = NewGroupLayout();
        AddRow(layout, _cmbBind);
        AddRow(layout, _txtBindCustom);
        AddRow(layout, _btnSaveBind, 0);
        box.Controls.Add(layout);
        return box;
    }

    /// <summary>Zuletzt gespeicherte Bind-Adresse in die Auswahl uebernehmen.</summary>
    private void LoadBindControls()
    {
        string saved = _settings.BindAddress?.Trim() ?? "0.0.0.0";
        if (saved == "0.0.0.0")
        {
            _cmbBind.SelectedIndex = 0;
        }
        else if (saved == "127.0.0.1")
        {
            _cmbBind.SelectedIndex = 1;
        }
        else
        {
            _cmbBind.SelectedIndex = 2;
            _txtBindCustom.Text = saved;
        }

        UpdateBindControls();
    }

    /// <summary>Custom-Feld nur bei "Eigene IP ..." bearbeitbar machen.</summary>
    private void UpdateBindControls()
    {
        bool custom = _cmbBind.SelectedIndex == 2;
        _txtBindCustom.Enabled = custom;
        _btnSaveBind.Enabled = !custom || !string.IsNullOrWhiteSpace(_txtBindCustom.Text);
    }

    /// <summary>Speichert die Bind-Adresse; bei gueltiger Aenderung Auto-Neustart.</summary>
    private async void OnSaveBind(object? sender, EventArgs e)
    {
        string target;
        if (_cmbBind.SelectedIndex == 0)
        {
            target = "0.0.0.0";
        }
        else if (_cmbBind.SelectedIndex == 1)
        {
            target = "127.0.0.1";
        }
        else
        {
            target = _txtBindCustom.Text.Trim();
            if (!IPAddress.TryParse(target, out IPAddress? parsed) ||
                (parsed.AddressFamily == System.Net.Sockets.AddressFamily.InterNetwork &&
                 target.Count(c => c == '.') != 3))
            {
                Warn("Bitte eine vollstaendige IP-Adresse eingeben (z. B. 192.168.1.50).");
                return;
            }
        }

        if (target == _settings.BindAddress)
        {
            _statusDetail.Text = "Bind-Adresse ist bereits " + target + ".";
            return;
        }

        _settings.BindAddress = target;
        _settings.Save();
        _agent.SetServiceHost(target);

        // Auto-Neustart, damit die neue Bind sofort gilt.
        bool wasRunning = _processRunning;
        if (wasRunning)
        {
            _stopRequested = true;
            await StopServiceAsync();
            _processRunning = false;
            _stopRequested = false;
            await StartServiceAsync();
        }

        _statusDetail.Text = wasRunning
            ? "Bind-Adresse auf " + target + " geaendert, Service startet neu \u2026"
            : "Bind-Adresse auf " + target + " gespeichert (gilt beim naechsten Start).";
        UpdateControls();
        await PollAsync();
    }

    private Control BuildPcGroup()
    {
        var box = NewGroup("PC");
        var layout = NewGroupLayout();
        AddRow(layout, _btnShutdown);
        AddRow(layout, _btnHibernate, 0);
        AddRow(layout, _btnCleanMem, 0);
        box.Controls.Add(layout);
        return box;
    }

    private Control BuildToolsPanel()
    {
        var layout = new TableLayoutPanel
        {
            ColumnCount = 1,
            Dock = DockStyle.Top,
            AutoSize = true,
            Margin = new Padding(0, 12, 0, 0),
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        AddRow(layout, _btnUpdate);
        AddRow(layout, _btnWeb);
        AddRow(layout, _btnRefresh);
        AddRow(layout, _btnExit, 0);
        _toolsLayout = layout;
        return layout;
    }

    private static GroupBox NewGroup(string title) => new()
    {
        Text = title,
        Dock = DockStyle.Top,
        AutoSize = true,
        Margin = new Padding(0, 0, 0, 14),
        Padding = new Padding(12, 6, 12, 12),
    };

    private static TableLayoutPanel NewGroupLayout()
    {
        var layout = new TableLayoutPanel
        {
            ColumnCount = 1,
            Dock = DockStyle.Top,
            AutoSize = true,
        };
        layout.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
        return layout;
    }

    private static void AddRow(TableLayoutPanel layout, Control control, int bottomMargin = 8)
    {
        // Zeile explizit anlegen: "RowCount - 1" waere beim ersten Eintrag -1.
        int row = layout.RowCount;
        layout.RowCount = row + 1;
        layout.RowStyles.Add(new RowStyle(SizeType.AutoSize));
        control.Dock = DockStyle.Top;
        control.Margin = new Padding(0, 0, 0, bottomMargin);
        layout.Controls.Add(control, 0, row);
    }

    private static Button NewButton(string text, int height = 32) => new()
    {
        Text = text,
        Height = height,
        Dock = DockStyle.Top,
        UseVisualStyleBackColor = true,
    };

    private ContextMenuStrip CreateTrayMenu()
    {
        var menu = new ContextMenuStrip();
        var open = new ToolStripMenuItem("Fenster \u00f6ffnen", null, (_, _) => ShowWindow());
        var web = new ToolStripMenuItem("Web-UI \u00f6ffnen", null, (_, _) => OpenWebUi());
        var exit = new ToolStripMenuItem("Beenden", null, (_, _) => ExitApp());
        menu.Items.AddRange(new ToolStripItem[]
        {
            _trayStatus,
            new ToolStripSeparator(),
            open,
            _trayStart,
            _trayStop,
            new ToolStripSeparator(),
            _trayWebUi,
            web,
            exit,
        });
        return menu;
    }

    // -----------------------------------------------------------------------
    // Status-Abfrage und Anzeige
    // -----------------------------------------------------------------------

    protected override void OnShown(EventArgs e)
    {
        base.OnShown(e);
        _ = InitializeAsync();
    }

    /// <summary>Mini-Agent sicherstellen, dann normalen Status pollen.</summary>
    private async Task InitializeAsync()
    {
        await EnsureMiniAgentAsync(showMessage: false);
        await PollAsync();
        if (!_updateCheckStarted)
        {
            _updateCheckStarted = true;
            _ = CheckForUpdateAsync();
        }
    }

    // -----------------------------------------------------------------------
    // Update (GitHub-Release, Installation nur per Klick)
    // -----------------------------------------------------------------------

    /// <summary>
    /// Hintergrund-Pruefung beim Start: Fehler (offline, Rate-Limit, Release
    /// ohne Desktop-Paket) bleiben immer still - kein Dialog, kein Hinweis.
    /// </summary>
    private async Task CheckForUpdateAsync()
    {
        try
        {
            GithubRelease release = await GithubReleases.LatestAsync();
            if (!GithubReleases.IsNewer(release.Tag, GithubReleases.InstalledVersion))
            {
                return;
            }

            _updateRelease = release;
            _updateAvailable = true;
            UpdateControls();
            _tray.ShowBalloonTip(
                5000,
                "PC Steuerung",
                $"Update {release.Tag} verf\u00fcgbar \u2013 im Fenster \u00fcber \u201eUpdate installieren\u201c.",
                ToolTipIcon.Info);
        }
        catch
        {
            // Bewusst still: die Pruefung darf den Start nie stoeren.
        }
    }

    private async void OnUpdateClick(object? sender, EventArgs e)
    {
        if (_updateBusy || _updateRelease is not { } release)
        {
            return;
        }

        _updateBusy = true;
        _btnUpdate.Enabled = false;
        _btnUpdate.Text = "Update wird heruntergeladen \u2026";
        try
        {
            string target = Path.Combine(Path.GetTempPath(), "pc-steuerung-update.exe");
            var progress = new Progress<int>(percent =>
            {
                _btnUpdate.Text = percent >= 0
                    ? $"Update wird heruntergeladen \u2026 {percent} %"
                    : "Update wird heruntergeladen \u2026";
            });
            string file = await GithubReleases.DownloadAsync(release, target, progress);
            _btnUpdate.Text = "Update wird installiert \u2026";
            GithubReleases.InstallAndRestart(file);
            ExitApp();
        }
        catch (Exception error)
        {
            _updateBusy = false;
            Warn($"Update fehlgeschlagen: {error.Message}");
            UpdateControls();
        }
    }

    private async Task PollAsync()
    {
        if (_polling || _exitRequested)
        {
            return;
        }

        _polling = true;
        try
        {
            ServiceState previousState = _state;
            ServiceStatus? status = await _agent.GetStatusAsync();
            _processRunning = _agent.IsServiceRunning();
            ApplyStatus(status);
            // Fremd-Stopp erkennen (z. B. "Service schliessen" vom Handy ueber
            // den Mini-Agenten): dann pausiert der Watchdog wie nach einem
            // manuellen Stopp, statt den Service wieder zu starten.
            if (status is null && !_processRunning && !_stopRequested &&
                previousState is ServiceState.Running or ServiceState.Starting)
            {
                MiniPing? ping = await _agent.GetMiniPingAsync();
                if (ping is not null && ping.LastStopRemote &&
                    ping.LastStopSeconds is int age && age <= 30)
                {
                    _stopRequested = true;
                    _externalStopDetected = true;
                    ApplyStatus(null);
                }
            }

            await RefreshMiniAsync();
            await WatchdogAsync();
        }
        catch
        {
            // Die Anzeige darf nie abstuerzen.
        }
        finally
        {
            _polling = false;
        }

        UpdateControls();
    }

    /// <summary>
    /// Uebersetzt Antwort/Prozess in die vier Zustaende:
    /// gelb = startet, gruen = laeuft, grau = gestoppt, rot = Fehler.
    /// </summary>
    private void ApplyStatus(ServiceStatus? status)
    {
        _pendingSeconds = status?.PendingShutdown ?? 0;

        if (status != null)
        {
            _startingSince = default;
            // Web-UI-Zustand kommt vom Agenten (webui.json) - nur Anzeige-Cache.
            _webUiEnabled = status.WebUiEnabled;
            if (_settings.WebUiEnabled != status.WebUiEnabled)
            {
                _settings.WebUiEnabled = status.WebUiEnabled;
                _settings.Save();
            }
            // Laeuft der Service (wieder), ist ein frueherer Stopp erledigt:
            // Watchdog darf bei einem spaeteren Absturz wieder eingreifen.
            _stopRequested = false;
            _externalStopDetected = false;
            SetState(ServiceState.Running, DotRunning, "Service l\u00e4uft",
                $"Energieplan: {AgentController.PlanLabel(status.PowerPlan)}" +
                $" \u00b7 Port {AgentController.Port}" +
                (status.Simulate ? " \u00b7 Simulation" : string.Empty));
        }
        else if (_processRunning)
        {
            if (_startingSince == default)
            {
                _startingSince = DateTime.UtcNow;
            }

            if ((DateTime.UtcNow - _startingSince).TotalSeconds < StartGraceSeconds)
            {
                SetState(ServiceState.Starting, DotStarting, "Service wird gestartet \u2026",
                    "Der lokale Dienst antwortet noch nicht.");
            }
            else
            {
                SetState(ServiceState.Error, DotError, "Service antwortet nicht",
                    $"Prozess l\u00e4uft, aber Port {AgentController.Port} liefert keine Antwort.");
            }
        }
        else
        {
            _startingSince = default;
            SetState(ServiceState.Stopped, DotStopped, "Service gestoppt",
                !_agent.ExeFound
                    ? "pc-agent.exe wurde nicht gefunden."
                    : _externalStopDetected
                        ? "Extern gestoppt (z. B. vom Handy) \u00b7 Watchdog pausiert."
                        : $"Port {AgentController.Port} \u00b7 nicht erreichbar");
        }

        if (!_agent.ExeFound)
        {
            SetState(ServiceState.Error, DotError, "Service nicht gefunden",
                "pc-agent.exe fehlt neben der App bzw. im Ordner \"PC Agent Rust\".");
        }
    }

    private void SetState(ServiceState state, Color color, string title, string detail)
    {
        _state = state;
        _dotColor = color;
        _statusTitle.Text = title;
        _statusDetail.Text = detail;
    }

    /// <summary>Mini-Agent-Status holen; bei Autostart auch neu starten.</summary>
    private async Task RefreshMiniAsync()
    {
        _miniRunning = await _agent.IsMiniRunningAsync();
        if (!_miniRunning && _settings.MiniAgentAutoStart &&
            (DateTime.UtcNow - _lastMiniStart).TotalSeconds >= 20)
        {
            _lastMiniStart = DateTime.UtcNow;
            await EnsureMiniAgentAsync(showMessage: false);
        }

        _miniState.Text = _miniRunning
            ? (_settings.MiniLan
                ? "Mini-Agent l\u00e4uft (Port 8001, im LAN erreichbar)."
                : "Mini-Agent l\u00e4uft (Port 8001, nur dieser PC).")
            : _agent.MiniExeFound
                ? "Mini-Agent ist aus."
                : "pc-mini-agent.exe wurde nicht gefunden.";
    }

    private async Task EnsureMiniAgentAsync(bool showMessage)
    {
        (bool ok, string message) = await _agent.EnsureMiniAsync();
        _miniRunning = ok;
        if (showMessage)
        {
            if (ok)
            {
                _tray.ShowBalloonTip(3000, "PC Steuerung", message, ToolTipIcon.Info);
            }
            else
            {
                Warn(message);
            }
        }

        UpdateControls();
    }

    /// <summary>
    /// Watchdog: startet einen gestoppten Dienst hoechstens alle 20 s neu.
    /// Nach einem manuellen "Service stoppen" bleibt der Dienst aus.
    /// </summary>
    private async Task WatchdogAsync()
    {
        if (!_settings.AutoStart || _stopRequested || !_agent.ExeFound ||
            _state != ServiceState.Stopped)
        {
            return;
        }

        if ((DateTime.UtcNow - _lastAutoStart).TotalSeconds < 20)
        {
            return;
        }

        _lastAutoStart = DateTime.UtcNow;
        await StartServiceAsync();
    }

    /// <summary>
    /// Startet `pc-agent.exe` bevorzugt ueber den Mini-Agenten und zeigt sofort
    /// "wird gestartet ..." (gelb). Ohne Mini-Agent wird direkt gestartet.
    /// </summary>
    private async Task StartServiceAsync()
    {
        (bool miniOk, _) = await _agent.EnsureMiniAsync();
        if (miniOk)
        {
            (bool started, _) = await _agent.StartMainViaMiniAsync(_settings.BindAddress);
            if (started)
            {
                _startingSince = DateTime.UtcNow;
                _processRunning = true;
                SetState(ServiceState.Starting, DotStarting, "Service wird gestartet \u2026",
                    "Der Mini-Agent hat den Service angefordert.");
                return;
            }
        }

        (bool ok, string message) = _agent.Start(_settings.BindAddress);
        if (!ok)
        {
            SetState(ServiceState.Error, DotError, "Service konnte nicht starten", message);
            return;
        }

        _startingSince = DateTime.UtcNow;
        _processRunning = true;
        SetState(ServiceState.Starting, DotStarting, "Service wird gestartet \u2026",
            "Der lokale Dienst antwortet noch nicht.");
    }

    /// <summary>Stoppt den Service bevorzugt ueber den Mini-Agenten.</summary>
    private async Task<(bool Ok, string Message)> StopServiceAsync()
    {
        if (await _agent.IsMiniRunningAsync())
        {
            (bool ok, string message) = await _agent.StopMainViaMiniAsync();
            if (ok)
            {
                return (ok, message);
            }
        }

        return _agent.Stop();
    }

    /// <summary>Schaltet nur die Web-UI; der Service und die API laufen weiter.</summary>
    private async Task ToggleWebUiAsync()
    {
        bool target = !_webUiEnabled;
        bool online = _state == ServiceState.Running;
        if (online)
        {
            string? error = await _agent.SetWebUiAsync(target);
            if (error is not null)
            {
                Warn($"Web-UI umschalten fehlgeschlagen: {error}");
                return;
            }
        }

        _webUiEnabled = target;
        _settings.WebUiEnabled = target;
        _settings.Save();
        UpdateControls();
        if (online)
        {
            await PollAsync();
        }
    }

    private void OnMiniAutoStartChanged()
    {
        if (_updatingMiniAutoStart)
        {
            return;
        }

        bool enabled = _chkMiniAutoStart.Checked;
        if (WindowsAutoStart.SetEnabled(enabled, _agent.MiniExePath))
        {
            _settings.MiniAgentAutoStart = enabled;
            _settings.Save();
            return;
        }

        Warn("Autostart konnte nicht ge\u00e4ndert werden.");
        _updatingMiniAutoStart = true;
        _chkMiniAutoStart.Checked = !enabled;
        _updatingMiniAutoStart = false;
    }

    /// <summary>
    /// Mini-Agent im LAN erreichbar machen (oder zurueck auf localhost). Der
    /// Mini-Agent liest die Einstellung beim Start; darum wird nur er neu
    /// gestartet, der grosse Service laeuft weiter.
    /// </summary>
    private async Task OnMiniLanChangedAsync()
    {
        bool enabled = _chkMiniLan.Checked;
        _settings.MiniLan = enabled;
        _settings.Save();

        if (_miniRunning)
        {
            _agent.StopMini();
            _miniRunning = false;
            await EnsureMiniAgentAsync(showMessage: false);
        }

        UpdateControls();
    }

    /// <summary>
    /// Service-Autostart bei der Windows-Anmeldung. Der Mini-Agent startet den
    /// Service dann beim eigenen Start einmalig; deshalb setzt das Einschalten
    /// den Mini-Agent-Autostart mit.
    /// </summary>
    private void OnServiceAutoStartChanged()
    {
        bool enabled = _chkServiceAutoStart.Checked;

        if (enabled && !WindowsAutoStart.IsEnabled())
        {
            if (!WindowsAutoStart.SetEnabled(true, _agent.MiniExePath))
            {
                Warn("Autostart konnte nicht ge\u00e4ndert werden.");
                _chkServiceAutoStart.Checked = false;
                return;
            }

            _updatingMiniAutoStart = true;
            _chkMiniAutoStart.Checked = true;
            _updatingMiniAutoStart = false;
            _settings.MiniAgentAutoStart = true;
        }

        _settings.ServiceAutoStart = enabled;
        _settings.Save();
        UpdateControls();
    }

    private void UpdateControls()
    {
        bool running = _state == ServiceState.Running;
        _btnStart.Enabled = !running && _state != ServiceState.Starting && _agent.ExeFound;
        _btnStop.Enabled = _processRunning;
        _btnToggleWebUi.Enabled = _processRunning;
        _btnToggleWebUi.Text = _webUiEnabled ? "Web-UI ausschalten" : "Web-UI einschalten";
        _webUiState.Text = _processRunning
            ? (_webUiEnabled
                ? "Web-UI ist an \u00b7 API/Handy laufen weiter."
                : "Web-UI ist aus \u00b7 API/Handy laufen weiter.")
            : (_webUiEnabled
                ? "Service aus \u00b7 Web-UI bleibt an, wenn der Service startet."
                : "Service aus \u00b7 Web-UI bleibt aus, wenn der Service startet.");
        _btnWeb.Enabled = running && _webUiEnabled;
        _btnEnsureMini.Enabled = !_miniRunning && _agent.MiniExeFound;
        _chkMiniAutoStart.Enabled = _agent.MiniExeFound;
        _chkMiniLan.Enabled = _agent.MiniExeFound;
        _chkServiceAutoStart.Enabled = _agent.MiniExeFound;
        _trayWebUi.Text = _btnToggleWebUi.Text;
        _trayWebUi.Enabled = _btnToggleWebUi.Enabled;
        _btnShutdown.Enabled = running;
        _btnHibernate.Enabled = running;
        _btnShutdown.Text = _pendingSeconds > 0
            ? $"Herunterfahren abbrechen (noch {_pendingSeconds} s)"
            : $"PC herunterfahren ({ShutdownDelaySeconds} s)";

        UpdateButtonRow();

        _tray.Icon = _state switch
        {
            ServiceState.Running => Icons.Running,
            ServiceState.Starting => Icons.Starting,
            ServiceState.Error => Icons.Error,
            _ => Icons.Stopped,
        };
        _tray.Text = Shorten("PC Steuerung \u2013 " + _statusTitle.Text, 60);
        _trayStatus.Text = _statusTitle.Text;
        _trayStart.Enabled = _btnStart.Enabled;
        _trayStop.Enabled = _btnStop.Enabled;
        _dot.Invalidate();
    }

    private static string Shorten(string text, int max) =>
        text.Length <= max ? text : text[..max];

    /// <summary>
    /// Update-Knopf: nur sichtbar bei verfuegbarem Update; Fortschrittstext
    /// steht auf dem Knopf und wird vom 2-s-Polling nicht ueberschrieben.
    /// Die AutoSize-Zeile kollabiert sonst nicht zuverlaessig - Hoehe explizit.
    /// </summary>
    private void UpdateButtonRow()
    {
        bool visible = _updateAvailable || _updateBusy;
        _btnUpdate.Visible = visible;
        if (_toolsLayout is not null && _toolsLayout.RowStyles.Count > 0)
        {
            RowStyle row = _toolsLayout.RowStyles[0];
            row.SizeType = visible ? SizeType.AutoSize : SizeType.Absolute;
            row.Height = visible ? 0 : 0;
        }

        if (!_updateBusy)
        {
            _btnUpdate.Enabled = _updateAvailable;
            _btnUpdate.Text = _updateRelease is { } release
                ? $"Update installieren ({release.Tag})"
                : "Update installieren";
        }
    }

    // -----------------------------------------------------------------------
    // Aktionen
    // -----------------------------------------------------------------------

    private async void OnStartService(object? sender, EventArgs e)
    {
        _stopRequested = false;
        _externalStopDetected = false;
        await StartServiceAsync();
        UpdateControls();
        await PollAsync();
    }

    private async void OnStopService(object? sender, EventArgs e)
    {
        // Manuell gestoppt: der Watchdog laesst den Dienst aus, bis "Service
        // starten" gedrueckt wird. Der Mini-Agent laeuft weiter.
        _stopRequested = true;
        _externalStopDetected = false;
        (bool ok, string message) = await StopServiceAsync();
        if (!ok)
        {
            Warn(message);
        }

        _processRunning = false;
        _startingSince = default;
        await PollAsync();
    }

    /// <summary>
    /// Ein Knopf, zwei Formen: ohne geplanten Shutdown "PC herunterfahren",
    /// mit geplantem Shutdown "Herunterfahren abbrechen (noch N s)".
    /// </summary>
    private async void OnShutdownClick(object? sender, EventArgs e)
    {
        if (_pendingSeconds > 0)
        {
            string? error = await _agent.PostAsync("/abort");
            if (error is null)
            {
                _pendingSeconds = 0;
            }
            else
            {
                Warn($"Abbrechen fehlgeschlagen: {error}");
            }
        }
        else
        {
            DialogResult answer = MessageBox.Show(
                this,
                $"Den PC in {ShutdownDelaySeconds} Sekunden herunterfahren?\n\n" +
                "Abbrechen ist danach \u00fcber denselben Knopf m\u00f6glich.",
                "PC herunterfahren",
                MessageBoxButtons.YesNo,
                MessageBoxIcon.Question,
                MessageBoxDefaultButton.Button2);
            if (answer != DialogResult.Yes)
            {
                return;
            }

            string? error = await _agent.PostAsync($"/shutdown?delay={ShutdownDelaySeconds}");
            if (error is null)
            {
                // Sofort umschalten, nicht erst mit der naechsten Abfrage.
                _pendingSeconds = ShutdownDelaySeconds;
            }
            else
            {
                Warn($"Herunterfahren fehlgeschlagen: {error}");
            }
        }

        UpdateControls();
        await PollAsync();
    }

    private async void OnHibernate(object? sender, EventArgs e)
    {
        string? error = await _agent.PostAsync("/hibernate");
        if (error is not null)
        {
            Warn($"Ruhezustand fehlgeschlagen: {error}");
            return;
        }

        _tray.ShowBalloonTip(3000, "PC Steuerung", "Ruhezustand ausgel\u00f6st.", ToolTipIcon.Info);
        await PollAsync();
    }

    private async void OnCleanMemory(object? sender, EventArgs e)
    {
        DialogResult answer = MessageBox.Show(
            this,
            "Arbeitsspeicher bereinigen?\n\n" +
            "Dies trimmt Working Sets, leert System-Caches, Modified Page List, " +
            "Standby-Liste (Admin), Registry Cache (Win 8.1+) und mehr.",
            "RAM bereinigen",
            MessageBoxButtons.YesNo,
            MessageBoxIcon.Question,
            MessageBoxDefaultButton.Button2);
        if (answer != DialogResult.Yes)
        {
            return;
        }

        string? error = await _agent.PostAsync("/clean-memory");
        if (error is not null)
        {
            Warn($"RAM bereinigen fehlgeschlagen: {error}");
        }
        else
        {
            _tray.ShowBalloonTip(3000, "PC Steuerung", "RAM bereinigt.", ToolTipIcon.Info);
        }
        await PollAsync();
    }

    private void OpenWebUi()
    {
        try
        {
            Process.Start(new ProcessStartInfo(_agent.ServiceUrl.ToString())
            {
                UseShellExecute = true,
            });
        }
        catch (Exception error)
        {
            Warn($"Browser konnte nicht ge\u00f6ffnet werden: {error.Message}");
        }
    }

    // -----------------------------------------------------------------------
    // Fenster / Tray
    // -----------------------------------------------------------------------

    private void ShowWindow()
    {
        Show();
        if (WindowState == FormWindowState.Minimized)
        {
            WindowState = FormWindowState.Normal;
        }

        Activate();
        BringToFront();
    }

    private void ExitApp()
    {
        _exitRequested = true;
        Close();
    }

    private void HideToTray()
    {
        Hide();
        if (_trayHintShown)
        {
            return;
        }

        _trayHintShown = true;
        _tray.ShowBalloonTip(
            4000,
            "PC Steuerung",
            "L\u00e4uft im Infobereich weiter. Beenden \u00fcber das Tray-Men\u00fc.",
            ToolTipIcon.Info);
    }

    private void Warn(string message) =>
        MessageBox.Show(this, message, "PC Steuerung", MessageBoxButtons.OK, MessageBoxIcon.Warning);

    protected override void OnFormClosing(FormClosingEventArgs e)
    {
        // X versteckt nur - der Dienst laeuft weiter. Beendet wird ueber
        // "Beenden" (oder wenn Windows herunterfaehrt).
        if (!_exitRequested && e.CloseReason == CloseReason.UserClosing)
        {
            e.Cancel = true;
            HideToTray();
            return;
        }

        base.OnFormClosing(e);
    }

    protected override void OnFormClosed(FormClosedEventArgs e)
    {
        _timer.Stop();
        _timer.Dispose();
        _tray.Visible = false;
        _tray.Dispose();
        base.OnFormClosed(e);
    }
}
