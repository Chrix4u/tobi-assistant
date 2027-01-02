namespace TobiAssistant.Core.Screen;

/// <summary>How the control that currently has focus must be treated.</summary>
public enum FocusProtection
{
    /// <summary>Confirmed not a protected field: text may be read and typed characters echoed.</summary>
    Safe,
    /// <summary>A password or otherwise protected field: nothing is read, nothing is echoed.</summary>
    Protected,
    /// <summary>The password status could not be established. Treated exactly like Protected (fail closed).</summary>
    Unknown,
}

/// <summary>
/// Fail-closed rules for protected fields (TA-MASTER-004 P0-4). Reading or echoing is
/// allowed only when the password status is known to be false; an unknown status is
/// as protected as a known password.
/// </summary>
public static class ProtectedFieldPolicy
{
    public static FocusProtection Decide(bool statusKnown, bool isPassword) =>
        !statusKnown ? FocusProtection.Unknown : isPassword ? FocusProtection.Protected : FocusProtection.Safe;

    public static bool MayReadValue(FocusProtection protection) => protection == FocusProtection.Safe;

    public static bool MayEcho(FocusProtection protection) => protection == FocusProtection.Safe;
}

/// <summary>
/// Tracks the most recent focus observation and refuses to echo keystrokes or read
/// text unless that observation is <see cref="FocusProtection.Safe"/> and still refers
/// to the control the request is about. A focus change that could not be mapped
/// (element vanished, access denied) leaves the guard in the Unknown state, so stale
/// knowledge about the previous control can never be used for the next one.
/// </summary>
public sealed class FocusGuard
{
    private string? _focusedId;
    private FocusProtection _protection = FocusProtection.Unknown;

    public FocusProtection Protection => _protection;
    public string? FocusedId => _focusedId;

    /// <summary>Records what was learned about the control that received focus.</summary>
    public void Observe(string? elementId, FocusProtection protection)
    {
        _focusedId = elementId;
        _protection = elementId == null ? FocusProtection.Unknown : protection;
    }

    /// <summary>Keystrokes may be echoed only when the control echoing is asked for is the focused, unprotected one.</summary>
    public bool CanEcho(string? currentFocusedId) =>
        _protection == FocusProtection.Safe && currentFocusedId != null && string.Equals(currentFocusedId, _focusedId, StringComparison.Ordinal);

    /// <summary>Text of <paramref name="elementId"/> may be read only when it is the focused, unprotected control.</summary>
    public bool CanReadText(string? elementId) => CanEcho(elementId);

    public void Reset() => Observe(null, FocusProtection.Unknown);
}
