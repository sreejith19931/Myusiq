' Starts the Myusiq watch sync pass with no window at all.
' wscript.exe runs this file, so no console is created.
Option Explicit

Dim shell, command
command = "powershell.exe -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File ""C:\Users\Sreejith\AndroidStudioProjects\Myusiq\tools\wear\Watch-Sync.ps1"" -Once"
Set shell = CreateObject("WScript.Shell")
' 0 = hidden window, False = do not wait.
shell.Run command, 0, False
