Option Explicit

Dim fso, shell, launcherDir, psScript, cmd
Set fso = CreateObject("Scripting.FileSystemObject")
Set shell = CreateObject("WScript.Shell")

launcherDir = fso.GetParentFolderName(WScript.ScriptFullName)
psScript = fso.BuildPath(launcherDir, "launch.ps1")
cmd = "powershell.exe -NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File """ & psScript & """ -IslandOnly"

shell.Run cmd, 0, False
