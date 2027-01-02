using System;
using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Interop;

namespace TobiAssistant.Windows.Services;

/// <summary>
/// TA-MASTER-004 P1 — an independent recovery control: a Tobi Assistant icon in the Windows
/// notification area while Tobi Screen keeps running after the main window was closed. Its menu
/// (open Tobi, stop Tobi Screen, exit) works without Tobi's speech, shortcuts or main window, so
/// a user who cannot get speech back still has a way to stop Tobi Screen. Built on
/// Shell_NotifyIcon directly (no WinForms dependency).
/// </summary>
public sealed class TrayIcon : IDisposable
{
    private const int WM_TRAY = 0x8000 + 100;       // app-defined callback message
    private const int WM_LBUTTONUP = 0x0202, WM_LBUTTONDBLCLK = 0x0203, WM_RBUTTONUP = 0x0205;
    private const int NIM_ADD = 0x0000, NIM_MODIFY = 0x0001, NIM_DELETE = 0x0002;
    private const int NIF_MESSAGE = 0x0001, NIF_ICON = 0x0002, NIF_TIP = 0x0004;
    private const int NOTIFYICON_VERSION_4 = 4;
    private const int LOAD_ICON = 0x0010, LR_DEFAULTSIZE = 0x0040;
    private const int IDI_APPLICATION = 32512;

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct NOTIFYICONDATA
    {
        public int cbSize; public IntPtr hWnd; public int uID; public int uFlags; public int uCallbackMessage; public IntPtr hIcon;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string szTip;
        public int dwState; public int dwStateMask;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 256)] public string szInfo;
        public int uVersion;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 64)] public string szInfoTitle;
        public int dwInfoFlags;
    }

    [DllImport("shell32.dll", CharSet = CharSet.Unicode)] private static extern bool Shell_NotifyIcon(int dwMessage, ref NOTIFYICONDATA lpData);
    [DllImport("user32.dll")] private static extern IntPtr LoadIcon(IntPtr hInstance, IntPtr lpIconName);
    [DllImport("user32.dll")] private static extern bool DestroyIcon(IntPtr hIcon);

    private readonly Window _window;
    private readonly HwndSource _source;
    private readonly IntPtr _icon;
    private readonly int _uId = new Random().Next(1, int.MaxValue);
    private bool _added;

    public Action? OnOpen { get; set; }
    public Action? OnStopScreenReader { get; set; }
    public Action? OnExit { get; set; }

    public TrayIcon(Window window)
    {
        _window = window;
        _source = HwndSource.FromHwnd(new WindowInteropHelper(window).EnsureHandle()) ?? throw new InvalidOperationException("The main window has no handle.");
        _source.AddHook(WndProc);
        _icon = LoadIcon(IntPtr.Zero, (IntPtr)IDI_APPLICATION);
    }

    public bool Show(string tip)
    {
        var data = new NOTIFYICONDATA
        {
            cbSize = Marshal.SizeOf<NOTIFYICONDATA>(), hWnd = _source.Handle, uID = _uId,
            uFlags = NIF_MESSAGE | NIF_ICON | NIF_TIP, uCallbackMessage = WM_TRAY, hIcon = _icon, szTip = tip,
            uVersion = NOTIFYICON_VERSION_4
        };
        _added = Shell_NotifyIcon(NIM_ADD, ref data);
        Shell_NotifyIcon(NIM_MODIFY, ref data);   // applies version 4 behaviour
        return _added;
    }

    private IntPtr WndProc(IntPtr hwnd, int msg, IntPtr wParam, IntPtr lParam, ref bool handled)
    {
        if (msg != WM_TRAY) return IntPtr.Zero;
        var mouse = lParam.ToInt32();
        if (mouse == WM_LBUTTONUP || mouse == WM_LBUTTONDBLCLK) { OnOpen?.Invoke(); handled = true; return IntPtr.Zero; }
        if (mouse == WM_RBUTTONUP) { ShowMenu(); handled = true; }
        return IntPtr.Zero;
    }

    private void ShowMenu()
    {
        var menu = new ContextMenu();
        menu.Items.Add(Item("Open Tobi Assistant", OnOpen));
        menu.Items.Add(Item("Stop Tobi Screen", OnStopScreenReader));
        menu.Items.Add(new Separator());
        menu.Items.Add(Item("Exit Tobi Assistant", OnExit));
        menu.Placement = System.Windows.Controls.Primitives.PlacementMode.MousePoint;
        menu.IsOpen = true;
    }

    private static MenuItem Item(string header, Action? action)
    {
        var item = new MenuItem { Header = header };
        item.Click += (_, _) => action?.Invoke();
        return item;
    }

    public void Dispose()
    {
        if (_added)
        {
            var data = new NOTIFYICONDATA { cbSize = Marshal.SizeOf<NOTIFYICONDATA>(), hWnd = _source.Handle, uID = _uId };
            Shell_NotifyIcon(NIM_DELETE, ref data);
        }
        _source.RemoveHook(WndProc);
        if (_icon != IntPtr.Zero) DestroyIcon(_icon);
    }
}
