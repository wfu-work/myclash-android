package main

/*
#include <stdlib.h>

typedef int (*mc_protect_socket_fn)(int fd);
typedef int (*mc_query_uid_fn)(int protocol, const char* source, const char* target);

static mc_protect_socket_fn g_protect_fn = NULL;
static mc_query_uid_fn g_query_uid_fn = NULL;

static inline void mc_set_c_callbacks(mc_protect_socket_fn pfn, mc_query_uid_fn qfn) {
    g_protect_fn = pfn;
    g_query_uid_fn = qfn;
}

static inline int mc_invoke_protect(int fd) {
    if (g_protect_fn == NULL) {
        return 0;
    }
    return g_protect_fn(fd);
}

static inline int mc_invoke_query_uid(int protocol, const char* source, const char* target) {
    if (g_query_uid_fn == NULL) {
        return -1;
    }
    return g_query_uid_fn(protocol, source, target);
}
*/
import "C"

import (
	"encoding/hex"
	"encoding/json"
	"strings"
	"unsafe"

	"myclashcore/engine"
)

func init() {
	engine.SetPlatformCallbacks(engine.PlatformCallbacks{
		ProtectSocket: func(fd int) bool {
			return C.mc_invoke_protect(C.int(fd)) != 0
		},
		QuerySocketUID: func(protocol int, source, target string) int {
			cSrc := C.CString(source)
			cDst := C.CString(target)
			defer C.free(unsafe.Pointer(cSrc))
			defer C.free(unsafe.Pointer(cDst))
			return int(C.mc_invoke_query_uid(C.int(protocol), cSrc, cDst))
		},
	})
}

//export mcRegisterCallbacks
func mcRegisterCallbacks(protectFn C.mc_protect_socket_fn, queryUidFn C.mc_query_uid_fn) {
	C.mc_set_c_callbacks(protectFn, queryUidFn)
}

//export mcInit
func mcInit(workDir *C.char, hexKey *C.char) *C.char {
	dir := C.GoString(workDir)
	rawKey, err := hex.DecodeString(strings.TrimSpace(C.GoString(hexKey)))
	if err != nil {
		return C.CString("密钥格式无效: " + err.Error())
	}
	if err := engine.Default().Init(dir, rawKey); err != nil {
		return C.CString(err.Error())
	}
	return C.CString("")
}

//export mcStart
func mcStart(optionsJson *C.char) *C.char {
	var opts engine.StartOptions
	if err := json.Unmarshal([]byte(C.GoString(optionsJson)), &opts); err != nil {
		return C.CString("启动参数错误: " + err.Error())
	}
	if err := engine.Default().Start(opts); err != nil {
		return C.CString(err.Error())
	}
	return C.CString("")
}

//export mcStop
func mcStop() *C.char {
	if err := engine.Default().Stop(); err != nil {
		return C.CString(err.Error())
	}
	return C.CString("")
}

//export mcDispatchJson
func mcDispatchJson(actionJson *C.char) *C.char {
	var req engine.ActionRequest
	if err := json.Unmarshal([]byte(C.GoString(actionJson)), &req); err != nil {
		return C.CString("操作指令解析失败: " + err.Error())
	}
	if err := engine.Default().Dispatch(req); err != nil {
		return C.CString(err.Error())
	}
	return C.CString("")
}

//export mcGetSnapshotJson
func mcGetSnapshotJson() *C.char {
	b, err := engine.Default().SnapshotJSON()
	if err != nil {
		return C.CString("{}")
	}
	return C.CString(string(b))
}

//export mcQueryTrafficPacked
func mcQueryTrafficPacked() C.longlong {
	return C.longlong(engine.Default().QueryTrafficNowPacked())
}

//export mcRuntimeStats
func mcRuntimeStats(flags, up, down *C.longlong) {
	running, tunActive, u, d := engine.Default().RuntimeStats()
	*flags = 0
	if running {
		*flags |= 1
	}
	if tunActive {
		*flags |= 2
	}
	*up, *down = C.longlong(u), C.longlong(d)
}

//export mcSuspend
func mcSuspend(suspended C.int) {
	engine.Default().SetSuspended(suspended != 0)
}

//export mcNotifyDnsChanged
func mcNotifyDnsChanged(dnsCsv *C.char) {
	csv := C.GoString(dnsCsv)
	var list []string
	if csv != "" {
		list = strings.Split(csv, ",")
	}
	engine.Default().NotifyDNSChanged(list)
}

//export mcForceGc
func mcForceGc() {
	engine.Default().ForceGC()
}

//export mcFreeString
func mcFreeString(ptr *C.char) {
	if ptr != nil {
		C.free(unsafe.Pointer(ptr))
	}
}

func main() {}

//export mcGetPulseJson
func mcGetPulseJson(connections, logs C.int) *C.char {
	b, err := engine.Default().PulseJSON(connections != 0, logs != 0)
	if err != nil {
		return C.CString("{}")
	}
	return C.CString(string(b))
}
