using System;
using System.IO;

namespace TobiAssistant.Windows.Services;

/// <summary>
/// Well-known local folders (TA-001A P1-10): document storage lives in
/// LOCAL AppData (no roaming — documents must not silently replicate to a
/// domain controller). The first run after the upgrade MIGRATES the old
/// roaming data so no documents, bookmarks or reading positions are lost;
/// migration problems are reported, never silent.
/// </summary>
public static class StoragePaths
{
    private static readonly string LegacyRoot =
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
            "LightworldTech", "TobiAssistant");

    private static readonly string Root =
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "LightworldTech", "TobiAssistant");

    public static string DatabaseFile => Path.Combine(Root, "tobi.db");
    public static string SettingsFile => Path.Combine(Root, "settings.json");
    public static string DocumentsRoot => Path.Combine(Root, "documents");

    /// <summary>Non-null when a migration ran or failed; the UI announces it.</summary>
    public static string? MigrationMessage { get; private set; }

    public static string DocumentDir(long documentId) =>
        Directory.CreateDirectory(Path.Combine(DocumentsRoot, documentId.ToString())).FullName;

    public static string EnsureRoot()
    {
        // --- one-time migration: roaming -> local (P1-10) ------------------
        if (Directory.Exists(LegacyRoot) && !Directory.Exists(Root))
        {
            try
            {
                Directory.CreateDirectory(Path.GetDirectoryName(Root)!);
                Directory.Move(LegacyRoot, Root);
                MigrationMessage =
                    "Your documents were moved to local app storage. Nothing was lost.";
            }
            catch (Exception)
            {
                MigrationMessage =
                    "Tobi Assistant could not move your existing documents from the old " +
                    "roaming folder to the new local folder. The old data is still safe at " +
                    LegacyRoot + ". New documents are stored in the new location. " +
                    "Close other programs, then try copying the old folder manually.";
            }
        }

        Directory.CreateDirectory(Root);
        Directory.CreateDirectory(DocumentsRoot);
        return Root;
    }

    /// <summary>Per-document export cache (TA-001A P1-11: removed on delete).</summary>
    public static string ExportDir(long documentId)
    {
        var dir = Path.Combine(Path.GetTempPath(), "TobiAssistant", "exports", documentId.ToString());
        Directory.CreateDirectory(dir);
        return dir;
    }

    public static string ExportsRoot() =>
        Path.Combine(Path.GetTempPath(), "TobiAssistant", "exports");
}
