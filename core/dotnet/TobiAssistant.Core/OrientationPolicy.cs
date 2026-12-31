namespace TobiAssistant.Core;

/// <summary>
/// Orientation retry policy (TA-001A P1-13): photos taken sideways or
/// upside-down often recognize nothing or garbage on the first pass; when
/// that happens the importer retries at the remaining 90° steps and keeps
/// the pass with the most recognized text. Pure logic, unit-tested;
/// Kotlin twin: domain/OrientationPolicy.kt.
/// </summary>
public static class OrientationPolicy
{
    public static readonly int[] RetryRotations = { 90, 180, 270 };

    /// <summary>True when the first pass recognized too little text to trust.</summary>
    public static bool NeedsRetry(int recognizedChars) =>
        recognizedChars < ImportPolicy.RetryOrientationBelowChars;

    /// <summary>
    /// Picks the rotation that recognized the most text; ties prefer the
    /// rotation closest to the base orientation (0 on ties with the base).
    /// </summary>
    public static int PickBest(int baseRotation, IReadOnlyList<(int rotation, int chars)> attempts)
    {
        if (attempts.Count == 0) return baseRotation;
        var best = attempts[0];
        foreach (var attempt in attempts)
        {
            if (attempt.chars > best.chars ||
                (attempt.chars == best.chars && Math.Abs(attempt.rotation - baseRotation) < Math.Abs(best.rotation - baseRotation)))
            {
                best = attempt;
            }
        }
        return best.rotation;
    }
}
