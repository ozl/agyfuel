' ===============================================================================
' Antigravity Limits - Hidden Background Collector Launcher
' ===============================================================================

Option Explicit

Dim WshShell
Dim fso
Dim scriptDir
Dim psScript
Dim evidenceFile
Dim cmd
Dim exitCode
Dim portArg
Dim quietMode
Dim args
Dim i
Dim argument
Dim quote

Set WshShell = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")

scriptDir = fso.GetParentFolderName(WScript.ScriptFullName)
WshShell.CurrentDirectory = scriptDir

psScript = scriptDir & "\start_and_verify_collector.ps1"
evidenceFile = scriptDir & "\..\evidence\collector_readiness_evidence.json"
quote = Chr(34)

portArg = "8765"
quietMode = False
Set args = WScript.Arguments

For i = 0 To args.Count - 1
    argument = LCase(args.Item(i))
    If Left(argument, 6) = "/port:" Then
        portArg = Mid(argument, 7)
    ElseIf argument = "/quiet" Then
        quietMode = True
    End If
Next

If Not fso.FileExists(psScript) Then
    If Not quietMode Then
        MsgBox _
            "Verification script not found:" & vbCrLf & psScript, _
            vbCritical + vbSystemModal, _
            "Antigravity Limits"
    End If
    WScript.Quit 1
End If

Sub TraceStage(stageName)
    Dim processEnvironment
    Dim traceDir
    Dim traceFile
    Dim traceStream

    Set processEnvironment = WshShell.Environment("Process")
    traceDir = processEnvironment("ANTIGRAVITY_TEST_TRACE_DIR")

    If traceDir = "" Then
        Exit Sub
    End If

    If Not fso.FolderExists(traceDir) Then
        fso.CreateFolder traceDir
    End If

    traceFile = traceDir & "\vbs_trace.log"
    Set traceStream = fso.OpenTextFile(traceFile, 8, True)

    traceStream.WriteLine _
        Now & _
        " STAGE=" & stageName & _
        " PORT=" & portArg

    traceStream.Close
End Sub

If fso.FileExists(evidenceFile) Then
    fso.DeleteFile evidenceFile, True
End If

cmd = _
    "powershell.exe" & _
    " -NoProfile" & _
    " -NonInteractive" & _
    " -WindowStyle Hidden" & _
    " -File " & quote & psScript & quote & _
    " -Port " & portArg

TraceStage "before_powershell"
exitCode = WshShell.Run(cmd, 0, True)
TraceStage "after_powershell_exit_" & CStr(exitCode)

If quietMode Then
    WScript.Quit exitCode
End If

If exitCode = 0 And fso.FileExists(evidenceFile) Then
    MsgBox _
        "Collector is running and verified on port " & _
        portArg & ".", _
        vbInformation + vbSystemModal, _
        "Antigravity Limits"
Else
    MsgBox _
        "Collector verification failed on port " & _
        portArg & " with exit code " & _
        CStr(exitCode) & ".", _
        vbExclamation + vbSystemModal, _
        "Antigravity Limits"
End If

WScript.Quit exitCode
