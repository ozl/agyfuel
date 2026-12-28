' ============================================================================
' Antigravity Limits - Workstation Bridge Control Panel (Popup-Free)
' ============================================================================

Option Explicit

Dim WshShell, fso, scriptDir, scriptPath, pythonExe, configPath, localAppData, ts
Set WshShell = CreateObject("WScript.Shell")
Set fso = CreateObject("Scripting.FileSystemObject")

scriptDir = fso.GetParentFolderName(WScript.ScriptFullName)
scriptPath = scriptDir & "\antigravity_collector.py"

' ============================================================================
' Zero-Console Deterministic Python Interpreter Resolution
' ============================================================================
localAppData = WshShell.ExpandEnvironmentStrings("%LOCALAPPDATA%")
configPath = localAppData & "\AntigravityLimits\python_interpreter.txt"
pythonExe = ""

If fso.FileExists(configPath) Then
    On Error Resume Next
    Set ts = fso.OpenTextFile(configPath, 1)
    If Not ts Is Nothing Then
        pythonExe = Trim(ts.ReadLine())
        ts.Close()
    End If
    On Error GoTo 0
End If

If Len(pythonExe) = 0 Or Not fso.FileExists(pythonExe) Then
    If fso.FileExists(scriptDir & "\python\pythonw.exe") Then
        pythonExe = scriptDir & "\python\pythonw.exe"
    ElseIf fso.FileExists(scriptDir & "\python\python.exe") Then
        pythonExe = scriptDir & "\python\python.exe"
    ElseIf fso.FileExists(scriptDir & "\runtime\pythonw.exe") Then
        pythonExe = scriptDir & "\runtime\pythonw.exe"
    ElseIf fso.FileExists(scriptDir & "\runtime\python.exe") Then
        pythonExe = scriptDir & "\runtime\python.exe"
    End If
End If

' Validate exact resolved path
If Len(pythonExe) = 0 Or Not fso.FileExists(pythonExe) Then
    MsgBox "Python interpreter configuration not found or invalid at:" & vbCrLf & _
           configPath & vbCrLf & vbCrLf & _
           "Please run LimitsCollectorSetup.bat or python collector/antigravity_collector.py --install-startup first.", _
           vbCritical + vbSystemModal, "Antigravity Limits - Python Missing"
    WScript.Quit 1
End If

Sub PromptAndPairWithEndpoint(isLoopbackOnly)
    Dim pairExit, endpointInput, valTmpFile, valExit, valTs, cleanedEndpoint, errMsg

    If isLoopbackOnly Then
        pairExit = WshShell.Run("""" & pythonExe & """ """ & scriptPath & """ --qr-pair --allow-loopback", 0, True)
        If pairExit <> 0 Then
            MsgBox "Failed to generate pairing code. Please ensure collector is running or run Repair.", vbCritical + vbSystemModal, "Antigravity Limits - Pairing"
        End If
        Exit Sub
    End If

    endpointInput = InputBox("Enter phone-reachable HTTPS collector endpoint:" & vbCrLf & vbCrLf & _
                             "Example: https://limits.your-domain.example/quota" & vbCrLf & vbCrLf & _
                             "(Leave blank or cancel to abort)", _
                             "Connect Phone - Remote Collector Address", _
                             "")

    endpointInput = Trim(endpointInput)
    If Len(endpointInput) = 0 Then
        Exit Sub
    End If

    ' Validate endpoint through collector validator
    valTmpFile = fso.GetSpecialFolder(2).Path & "\" & fso.GetTempName()
    valExit = WshShell.Run("""" & pythonExe & """ """ & scriptPath & """ --validate-pairing-endpoint """ & Replace(endpointInput, """", "") & """ --validation-output-file """ & valTmpFile & """", 0, True)

    cleanedEndpoint = ""
    errMsg = ""
    If fso.FileExists(valTmpFile) Then
        On Error Resume Next
        Set valTs = fso.OpenTextFile(valTmpFile, 1)
        If Not valTs Is Nothing Then
            If valExit = 0 Then
                cleanedEndpoint = Trim(valTs.ReadAll())
            Else
                errMsg = Trim(valTs.ReadAll())
            End If
            valTs.Close()
        End If
        fso.DeleteFile valTmpFile, True
        On Error GoTo 0
    End If

    If valExit <> 0 Then
        If Len(errMsg) = 0 Then
            errMsg = "Invalid HTTPS endpoint URL. The URL must use https://, include a valid host, and have no embedded credentials."
        End If
        MsgBox "Cannot generate pairing code:" & vbCrLf & vbCrLf & errMsg, vbExclamation + vbSystemModal, "Connect Phone - Invalid Address"
        Exit Sub
    End If

    If Len(cleanedEndpoint) = 0 Then
        cleanedEndpoint = endpointInput
    End If

    pairExit = WshShell.Run("""" & pythonExe & """ """ & scriptPath & """ --qr-pair --endpoint """ & cleanedEndpoint & """", 0, True)
    If pairExit <> 0 Then
        MsgBox "Failed to generate pairing code. Please ensure collector is running or run Repair.", vbCritical + vbSystemModal, "Antigravity Limits - Pairing"
    End If
End Sub

Dim autoPromptPair
autoPromptPair = False
If WScript.Arguments.Count > 0 Then
    If WScript.Arguments(0) = "--setup-done" Then
        autoPromptPair = True
    End If
End If

If autoPromptPair Then
    Dim setupMsg
    setupMsg = "Antigravity Limits Collector has been successfully installed and started in the background!" & vbCrLf & vbCrLf & _
               "Would you like to connect your Android phone now with a phone-reachable HTTPS endpoint?"
    Dim ans
    ans = MsgBox(setupMsg, vbYesNo + vbInformation + vbSystemModal, "Antigravity Limits Setup Complete")
    If ans = vbYes Then
        PromptAndPairWithEndpoint False
    End If
    WScript.Quit 0
End If

' Interactive Control Menu
Dim choice, promptText, titleText, exitCode
titleText = "Antigravity Limits - Bridge Controller"
promptText = "Select an option:" & vbCrLf & vbCrLf & _
             "1 - Connect Phone (QR Code & PIN)" & vbCrLf & _
             "2 - Check Bridge Status" & vbCrLf & _
             "3 - Start Background Collector" & vbCrLf & _
             "4 - Stop Background Collector" & vbCrLf & _
             "5 - Repair Setup & Restart Bridge" & vbCrLf & _
             "6 - Uninstall Collector (Keep Credentials)" & vbCrLf & _
             "7 - Clean Uninstall (Purge All Credentials)" & vbCrLf & _
             "8 - Connect Phone (Advanced Loopback / ADB Reverse)" & vbCrLf & _
             "0 - Exit"

choice = InputBox(promptText, titleText, "1")

If Len(choice) = 0 Or choice = "0" Then
    WScript.Quit 0
End If

Select Case Trim(choice)
    Case "1"
        PromptAndPairWithEndpoint False
    Case "8"
        PromptAndPairWithEndpoint True
    Case "2"
        Dim tmpFile, outJson, msg
        tmpFile = fso.GetSpecialFolder(2).Path & "\" & fso.GetTempName()
        exitCode = WshShell.Run("""" & pythonExe & """ """ & scriptPath & """ --status-file """ & tmpFile & """", 0, True)
        If exitCode = 0 And fso.FileExists(tmpFile) Then
            On Error Resume Next
            Set ts = fso.OpenTextFile(tmpFile, 1)
            If Not ts Is Nothing Then
                outJson = ts.ReadAll()
                ts.Close()
            End If
            On Error GoTo 0
        Else
            outJson = "{""running"": false, ""verified"": false}"
        End If
        If fso.FileExists(tmpFile) Then
            On Error Resume Next
            fso.DeleteFile tmpFile, True
            On Error GoTo 0
        End If
        If InStr(outJson, """running"": true") > 0 And InStr(outJson, """verified"": true") > 0 Then
            msg = "Antigravity Limits Collector is RUNNING (Verified)." & vbCrLf & vbCrLf & outJson
            MsgBox msg, vbInformation + vbSystemModal, "Bridge Status: Active"
        Else
            msg = "Antigravity Limits Collector is STOPPED or UNVERIFIED." & vbCrLf & vbCrLf & outJson
            MsgBox msg, vbExclamation + vbSystemModal, "Bridge Status: Offline"
        End If
    Case "3"
        Dim startTmpFile, startExit, verifyAttempts, startVerified, startJson, startTs, alreadyRunning
        startTmpFile = fso.GetSpecialFolder(2).Path & "\" & fso.GetTempName()
        alreadyRunning = False
        startExit = WshShell.Run("""" & pythonExe & """ """ & scriptPath & """ --status-file """ & startTmpFile & """", 0, True)
        If startExit = 0 And fso.FileExists(startTmpFile) Then
            On Error Resume Next
            Set startTs = fso.OpenTextFile(startTmpFile, 1)
            If Not startTs Is Nothing Then
                startJson = startTs.ReadAll()
                startTs.Close()
            End If
            On Error GoTo 0
            If fso.FileExists(startTmpFile) Then
                On Error Resume Next
                fso.DeleteFile startTmpFile, True
                On Error GoTo 0
            End If
            If InStr(startJson, """running"": true") > 0 And InStr(startJson, """verified"": true") > 0 Then
                alreadyRunning = True
            End If
        ElseIf fso.FileExists(startTmpFile) Then
            On Error Resume Next
            fso.DeleteFile startTmpFile, True
            On Error GoTo 0
        End If

        If alreadyRunning Then
            MsgBox "Collector is already running and verified active on port 8765.", vbInformation + vbSystemModal, "Bridge Status: Active"
        Else
            Dim startCmd
            startCmd = Chr(34) & pythonExe & Chr(34) & " " & Chr(34) & scriptPath & Chr(34) & " --host 127.0.0.1 --port 8765"
            startExit = WshShell.Run(startCmd, 0, False)
            startVerified = False
            For verifyAttempts = 1 To 10
                WScript.Sleep 500
                startExit = WshShell.Run(Chr(34) & pythonExe & Chr(34) & " " & Chr(34) & scriptPath & Chr(34) & " --status-file " & Chr(34) & startTmpFile & Chr(34), 0, True)
                If startExit = 0 And fso.FileExists(startTmpFile) Then
                    On Error Resume Next
                    Set startTs = fso.OpenTextFile(startTmpFile, 1)
                    If Not startTs Is Nothing Then
                        startJson = startTs.ReadAll()
                        startTs.Close()
                    End If
                    On Error GoTo 0
                    If fso.FileExists(startTmpFile) Then
                        On Error Resume Next
                        fso.DeleteFile startTmpFile, True
                        On Error GoTo 0
                    End If
                    If InStr(startJson, """running"": true") > 0 And InStr(startJson, """verified"": true") > 0 Then
                        startVerified = True
                        Exit For
                    End If
                ElseIf fso.FileExists(startTmpFile) Then
                    On Error Resume Next
                    fso.DeleteFile startTmpFile, True
                    On Error GoTo 0
                End If
            Next
            If fso.FileExists(startTmpFile) Then
                On Error Resume Next
                fso.DeleteFile startTmpFile, True
                On Error GoTo 0
            End If
            If startVerified Then
                MsgBox "Collector newly started and verified active on port 8765.", vbInformation + vbSystemModal, "Bridge Status: Active"
            Else
                MsgBox "Collector start command dispatched, but port verification timed out." & vbCrLf & _
                       "Please check bridge status or run repair.", vbExclamation + vbSystemModal, "Bridge Status: Warning"
            End If
        End If
    Case "4"
        exitCode = WshShell.Run("""" & pythonExe & """ """ & scriptPath & """ --stop", 0, True)
        If exitCode = 0 Then
            MsgBox "Collector has been stopped.", vbInformation + vbSystemModal, titleText
        Else
            MsgBox "Failed to stop collector (or collector was not running).", vbExclamation + vbSystemModal, titleText
        End If
    Case "5"
        exitCode = WshShell.Run("""" & pythonExe & """ """ & scriptPath & """ --repair", 0, True)
        If exitCode = 0 Then
            MsgBox "Collector repair complete. Background instance restarted.", vbInformation + vbSystemModal, titleText
        Else
            MsgBox "Collector repair failed. Please check logs.", vbCritical + vbSystemModal, titleText
        End If
    Case "6"
        Dim confKeep
        confKeep = MsgBox("Are you sure you want to uninstall Antigravity Limits Collector?" & vbCrLf & vbCrLf & _
                          "This will stop the collector and remove it from Windows Startup." & vbCrLf & _
                          "Your paired phone tokens and configuration will be PRESERVED.", vbYesNo + vbQuestion + vbSystemModal, titleText)
        If confKeep = vbYes Then
            exitCode = WshShell.Run("""" & pythonExe & """ """ & scriptPath & """ --uninstall", 0, True)
            If exitCode = 0 Then
                MsgBox "Collector stopped and removed from Windows Startup." & vbCrLf & _
                       "Credentials preserved for future upgrade or reinstall.", vbInformation + vbSystemModal, titleText
            Else
                MsgBox "Failed to complete uninstallation.", vbExclamation + vbSystemModal, titleText
            End If
        End If
    Case "7"
        Dim confClean
        confClean = MsgBox("WARNING: Clean Uninstall will stop the collector, remove it from Windows Startup, and PERMANENTLY PURGE all stored credentials (bridge tokens and API keys)." & vbCrLf & vbCrLf & _
                           "Are you absolutely sure you want to purge all data?", vbYesNo + vbExclamation + vbSystemModal, "Antigravity Limits - Clean Uninstall")
        If confClean = vbYes Then
            exitCode = WshShell.Run("""" & pythonExe & """ """ & scriptPath & """ --uninstall-clean", 0, True)
            If exitCode = 0 Then
                MsgBox "Collector completely uninstalled and all credentials purged.", vbInformation + vbSystemModal, titleText
            Else
                MsgBox "Failed to complete clean uninstallation.", vbCritical + vbSystemModal, titleText
            End If
        End If
    Case Else
        MsgBox "Invalid choice.", vbExclamation + vbSystemModal, titleText
End Select
