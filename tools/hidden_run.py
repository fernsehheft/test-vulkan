"""Run a program on a separate Win32 desktop that is never shown.

Windows created there cannot appear on the user's screen, take the keyboard
focus, or move the user's mouse, because the desktop never receives input.
The whole process tree is placed in a job object, so nothing outlives the run.

Usage: python hidden_run.py [--timeout SECONDS] [--wait SECONDS] [--log FILE] [--cwd DIR] -- program args...
"""
import argparse
import ctypes
import os
import subprocess
import sys
from ctypes import wintypes as w

k32 = ctypes.WinDLL("kernel32", use_last_error=True)
u32 = ctypes.WinDLL("user32", use_last_error=True)

# One desktop per run, so parallel runs do not compete for window focus.
DESKTOP = f"PyroclastTest{os.getpid()}"
GENERIC_ALL = 0x10000000
BELOW_NORMAL_PRIORITY_CLASS = 0x4000
CREATE_SUSPENDED = 0x4
CREATE_NO_WINDOW = 0x08000000
STARTF_USESTDHANDLES = 0x100
KILL_ON_JOB_CLOSE = 0x2000
WAIT_TIMEOUT = 0x102


class STARTUPINFO(ctypes.Structure):
    _fields_ = [
        ("cb", w.DWORD), ("lpReserved", w.LPWSTR), ("lpDesktop", w.LPWSTR),
        ("lpTitle", w.LPWSTR), ("dwX", w.DWORD), ("dwY", w.DWORD),
        ("dwXSize", w.DWORD), ("dwYSize", w.DWORD), ("dwXCountChars", w.DWORD),
        ("dwYCountChars", w.DWORD), ("dwFillAttribute", w.DWORD),
        ("dwFlags", w.DWORD), ("wShowWindow", w.WORD), ("cbReserved2", w.WORD),
        ("lpReserved2", ctypes.c_void_p), ("hStdInput", w.HANDLE),
        ("hStdOutput", w.HANDLE), ("hStdError", w.HANDLE),
    ]


class PROCESS_INFORMATION(ctypes.Structure):
    _fields_ = [("hProcess", w.HANDLE), ("hThread", w.HANDLE),
                ("dwProcessId", w.DWORD), ("dwThreadId", w.DWORD)]


class SECURITY_ATTRIBUTES(ctypes.Structure):
    _fields_ = [("nLength", w.DWORD), ("lpSecurityDescriptor", ctypes.c_void_p),
                ("bInheritHandle", w.BOOL)]


class JOB_LIMITS(ctypes.Structure):
    # JOBOBJECT_EXTENDED_LIMIT_INFORMATION
    _fields_ = [
        ("PerProcessUserTimeLimit", ctypes.c_int64), ("PerJobUserTimeLimit", ctypes.c_int64),
        ("LimitFlags", w.DWORD), ("MinimumWorkingSetSize", ctypes.c_size_t),
        ("MaximumWorkingSetSize", ctypes.c_size_t), ("ActiveProcessLimit", w.DWORD),
        ("Affinity", ctypes.c_size_t), ("PriorityClass", w.DWORD),
        ("SchedulingClass", w.DWORD), ("IoInfo", ctypes.c_uint64 * 6),
        ("ProcessMemoryLimit", ctypes.c_size_t), ("JobMemoryLimit", ctypes.c_size_t),
        ("PeakProcessMemoryUsed", ctypes.c_size_t), ("PeakJobMemoryUsed", ctypes.c_size_t),
    ]


u32.CreateDesktopW.restype = w.HANDLE
u32.CreateDesktopW.argtypes = [w.LPCWSTR, ctypes.c_void_p, ctypes.c_void_p, w.DWORD, w.DWORD, ctypes.c_void_p]
k32.CreateJobObjectW.restype = w.HANDLE
k32.CreateJobObjectW.argtypes = [ctypes.c_void_p, w.LPCWSTR]
k32.SetInformationJobObject.argtypes = [w.HANDLE, ctypes.c_int, ctypes.c_void_p, w.DWORD]
k32.AssignProcessToJobObject.argtypes = [w.HANDLE, w.HANDLE]
k32.TerminateJobObject.argtypes = [w.HANDLE, w.UINT]
k32.ResumeThread.argtypes = [w.HANDLE]
k32.WaitForSingleObject.argtypes = [w.HANDLE, w.DWORD]
k32.GetExitCodeProcess.argtypes = [w.HANDLE, ctypes.POINTER(w.DWORD)]
k32.CreateFileW.restype = w.HANDLE
k32.CreateFileW.argtypes = [w.LPCWSTR, w.DWORD, w.DWORD, ctypes.c_void_p, w.DWORD, w.DWORD, w.HANDLE]
k32.CreateProcessW.argtypes = [w.LPCWSTR, w.LPWSTR, ctypes.c_void_p, ctypes.c_void_p, w.BOOL, w.DWORD,
                               ctypes.c_void_p, w.LPCWSTR, ctypes.c_void_p, ctypes.c_void_p]


k32.CreateMutexW.restype = w.HANDLE
k32.CreateMutexW.argtypes = [ctypes.c_void_p, w.BOOL, w.LPCWSTR]


def check(ok, what):
    if not ok or ok == w.HANDLE(-1).value:
        raise OSError(f"{what} failed: {ctypes.WinError(ctypes.get_last_error())}")
    return ok


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--timeout", type=float, default=300)
    p.add_argument("--wait", type=float, default=1500, help="seconds to wait for another run to finish")
    p.add_argument("--log", default="hidden_run.log")
    p.add_argument("--cwd", default=None)
    p.add_argument("command", nargs=argparse.REMAINDER)
    a = p.parse_args()
    command = a.command[1:] if a.command[:1] == ["--"] else a.command
    if not command:
        p.error("no program given")

    # Only one test program at a time on this PC: parallel games would distort
    # each other's measurements and could exhaust the user's memory. Windows
    # releases the mutex when this process ends, however that happens.
    mutex = check(k32.CreateMutexW(None, False, "Local\\PyroclastTestRun"), "CreateMutex")
    if k32.WaitForSingleObject(mutex, 0) == WAIT_TIMEOUT:
        print("waiting for another test run to finish", flush=True)
        if k32.WaitForSingleObject(mutex, int(a.wait * 1000)) == WAIT_TIMEOUT:
            print("another test run is still active, giving up", flush=True)
            return 125

    check(u32.CreateDesktopW(DESKTOP, None, None, 0, GENERIC_ALL, None), "CreateDesktop")

    job = check(k32.CreateJobObjectW(None, None), "CreateJobObject")
    limits = JOB_LIMITS(LimitFlags=KILL_ON_JOB_CLOSE)
    check(k32.SetInformationJobObject(job, 9, ctypes.byref(limits), ctypes.sizeof(limits)), "SetInformationJobObject")

    inherit = SECURITY_ATTRIBUTES(ctypes.sizeof(SECURITY_ATTRIBUTES), None, True)
    log = check(k32.CreateFileW(a.log, 0x40000000, 3, ctypes.byref(inherit), 2, 0x80, None), "CreateFile(log)")
    nul = check(k32.CreateFileW("NUL", 0x80000000, 3, ctypes.byref(inherit), 3, 0, None), "CreateFile(NUL)")

    si = STARTUPINFO(cb=ctypes.sizeof(STARTUPINFO), lpDesktop="WinSta0\\" + DESKTOP,
                     dwFlags=STARTF_USESTDHANDLES, hStdInput=nul, hStdOutput=log, hStdError=log)
    pi = PROCESS_INFORMATION()
    cmdline = ctypes.create_unicode_buffer(subprocess.list2cmdline(command))
    flags = CREATE_SUSPENDED | CREATE_NO_WINDOW | BELOW_NORMAL_PRIORITY_CLASS
    check(k32.CreateProcessW(None, cmdline, None, None, True, flags, None, a.cwd,
                             ctypes.byref(si), ctypes.byref(pi)), "CreateProcess")
    # Assign before the first instruction runs, so no child can escape the job.
    if not k32.AssignProcessToJobObject(job, pi.hProcess):
        error = ctypes.WinError(ctypes.get_last_error())
        k32.TerminateProcess(w.HANDLE(pi.hProcess), 1)
        raise OSError(f"AssignProcessToJobObject failed: {error}")
    k32.ResumeThread(pi.hThread)
    print(f"pid {pi.dwProcessId} on hidden desktop", flush=True)

    waited = k32.WaitForSingleObject(pi.hProcess, int(a.timeout * 1000))
    if waited == WAIT_TIMEOUT:
        print("timeout, stopping", flush=True)
        k32.TerminateJobObject(job, 124)
        return 124
    code = w.DWORD()
    k32.GetExitCodeProcess(pi.hProcess, ctypes.byref(code))
    print(f"exit code {code.value}", flush=True)
    return code.value & 0xFFFFFFFF


if __name__ == "__main__":
    sys.exit(main())
