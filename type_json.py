import subprocess, time, os
adb = os.path.expandvars('%LOCALAPPDATA%\\Android\\Sdk\\platform-tools\\adb.exe')
subprocess.run([adb, 'shell', 'input', 'tap', '805', '1823'])
time.sleep(1)
subprocess.run([adb, 'shell', 'input', 'tap', '1232', '746'])
time.sleep(1)
subprocess.run([adb, 'shell', 'input', 'tap', '600', '1600'])
time.sleep(1)
subprocess.run([adb, 'shell', 'input', 'text', '{"endpoint":"http://127.0.0.1:8765/quota","code":"715894","exp":1790387117}'])
subprocess.run([adb, 'shell', 'input', 'tap', '1051', '1823'])

