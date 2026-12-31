using System;
using System.IO;

namespace TobiAssistant.Windows.Services;

/// <summary>Well-known local folders. No registry, no roaming: user-scoped only.</summary>
public static class StoragePaths
{
    private static readonly string Root =
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData),
            "LightworldTech", "TobiAssistant");

    public static string DatabaseFile => Path.Combine(Root, "tobi.db");
    public static string SettingsFile => Path.Combine(Root, "settings.json");
    public static string DocumentsRoot => Path.Combine(Root, "documents");

    public static string DocumentDir(long documentId) =>
        Directory.CreateDirectory(Path.Combine(DocumentsRoot, documentId.ToString())).FullName;

    public static string EnsureRoot()
    {
        Directory.CreateDirectory(Root);
        Directory.CreateDirectory(DocumentsRoot);
        return Root;
    }

    public static string ExportsDir()
    {
        var dir = Path.Combine(Path.GetTempPath(), "TobiAssistant", "exports");
        Directory.CreateDirectory(dir);
        return dir;
    }
}
