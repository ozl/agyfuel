using System;
using System.ComponentModel;
using System.Runtime.InteropServices;
using Microsoft.Win32.SafeHandles;

namespace LimitsCollectorTests {
    // Loaded explicitly by native adapters; importing PowerShell helpers does not compile this file.
    public static class ProcessNative {
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern SafeProcessHandle OpenProcess(uint access, bool inherit, int processId);
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool GetProcessTimes(SafeProcessHandle handle, out long creation, out long exit, out long kernel, out long user);
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool TerminateProcess(SafeProcessHandle handle, uint code);
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern uint WaitForSingleObject(SafeProcessHandle handle, uint milliseconds);
        [DllImport("kernel32.dll", SetLastError = true)]
        private static extern bool CloseHandle(IntPtr handle);
        [DllImport("shell32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
        private static extern IntPtr CommandLineToArgvW(string command, out int count);
        [DllImport("kernel32.dll")]
        private static extern IntPtr LocalFree(IntPtr memory);

        public static SafeProcessHandle Open(int processId, bool terminate) {
            var handle = OpenProcess(0x1000U | 0x100000U | (terminate ? 1U : 0U), false, processId);
            if (handle.IsInvalid) {
                int error = Marshal.GetLastWin32Error();
                handle.Dispose();
                throw new Win32Exception(error);
            }
            return handle;
        }
        public static long Creation(SafeProcessHandle handle) {
            long creation, exit, kernel, user;
            if (!GetProcessTimes(handle, out creation, out exit, out kernel, out user))
                throw new Win32Exception(Marshal.GetLastWin32Error());
            if (creation <= 0) throw new InvalidOperationException("Missing process creation identity.");
            return creation;
        }
        public static bool Exited(SafeProcessHandle handle, uint milliseconds) {
            uint result = WaitForSingleObject(handle, milliseconds);
            if (result == 0) return true;
            if (result == 0x102) return false;
            if (result == 0xffffffff) throw new Win32Exception(Marshal.GetLastWin32Error());
            throw new InvalidOperationException("Unexpected process wait result.");
        }
        public static void TerminateAndWait(SafeProcessHandle handle) {
            if (Exited(handle, 0)) return;
            if (!TerminateProcess(handle, 1)) throw new Win32Exception(Marshal.GetLastWin32Error());
            if (!Exited(handle, 5000)) throw new TimeoutException("Test process termination timed out.");
        }
        public static void Close(SafeProcessHandle handle) {
            if (handle == null || handle.IsClosed || handle.IsInvalid) return;
            // Single-threaded harness owns this handle. Prevent an automatic second close.
            IntPtr raw = handle.DangerousGetHandle();
            handle.SetHandleAsInvalid();
            if (!CloseHandle(raw)) throw new Win32Exception(Marshal.GetLastWin32Error());
            handle.Dispose();
        }
        public static string[] Arguments(string command) {
            int count;
            IntPtr memory = CommandLineToArgvW(command, out count);
            if (memory == IntPtr.Zero) throw new Win32Exception(Marshal.GetLastWin32Error());
            try {
                var arguments = new string[count];
                for (int i = 0; i < count; i++)
                    arguments[i] = Marshal.PtrToStringUni(Marshal.ReadIntPtr(memory, i * IntPtr.Size));
                return arguments;
            } finally {
                if (LocalFree(memory) != IntPtr.Zero) throw new InvalidOperationException("Argument buffer release failed.");
            }
        }
    }
}
