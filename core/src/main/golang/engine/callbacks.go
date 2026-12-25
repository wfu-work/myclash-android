package engine

import (
	"bufio"
	"encoding/hex"
	"errors"
	"net/netip"
	"os"
	"strconv"
	"strings"
	"sync/atomic"
	"syscall"

	"github.com/metacubex/mihomo/component/dialer"
	"github.com/metacubex/mihomo/component/process"
	C "github.com/metacubex/mihomo/constant"
)

var errSocketProtectFailed = errors.New("vpn socket protect(fd) failed; blocking outbound dial to prevent routing loop")

type PlatformCallbacks struct {
	ProtectSocket  func(fd int) bool
	QuerySocketUID func(protocol int, source, target string) int
}

var activeCallbacks atomic.Pointer[PlatformCallbacks]
var tunProtectRequired atomic.Bool

func SetPlatformCallbacks(cb PlatformCallbacks) {
	copyCb := cb
	activeCallbacks.Store(&copyCb)
}

func setTunProtectionActive(active bool) {
	tunProtectRequired.Store(active)
}

func installMihomoHooks() {
	dialer.DefaultSocketHook = func(network, address string, conn syscall.RawConn) error {
		if !tunProtectRequired.Load() {
			return nil
		}
		cb := activeCallbacks.Load()
		if cb == nil || cb.ProtectSocket == nil {
			return errSocketProtectFailed
		}
		var protected bool
		ctrlErr := conn.Control(func(fd uintptr) {
			protected = cb.ProtectSocket(int(fd))
		})
		if ctrlErr != nil {
			return ctrlErr
		}
		if !protected {
			return errSocketProtectFailed
		}
		return nil
	}

	process.DefaultPackageNameResolver = func(metadata *C.Metadata) (string, error) {
		if metadata == nil || !metadata.SourceValid() {
			return "", process.ErrPlatformNotSupport
		}
		proto := syscall.IPPROTO_TCP
		if metadata.NetWork == C.UDP {
			proto = syscall.IPPROTO_UDP
		}
		uid := -1
		if cb := activeCallbacks.Load(); cb != nil && cb.QuerySocketUID != nil {
			dstAddr := ""
			if metadata.DstIP.IsValid() && metadata.DstPort != 0 {
				dstAddr = netip.AddrPortFrom(metadata.DstIP.Unmap(), metadata.DstPort).String()
			}
			uid = cb.QuerySocketUID(proto, metadata.SourceAddrPort().String(), dstAddr)
		}
		if uid < 0 {
			uid = lookupProcNetUID(metadata.NetWork == C.UDP, metadata.SourceAddrPort())
		}
		if uid >= 0 {
			metadata.Uid = uint32(uid)
			return strconv.Itoa(uid), nil
		}
		return "", process.ErrNotFound
	}
}

func lookupProcNetUID(isUDP bool, src netip.AddrPort) int {
	paths := []string{"/proc/net/tcp", "/proc/net/tcp6"}
	if isUDP {
		paths = []string{"/proc/net/udp", "/proc/net/udp6"}
	}
	wantPortHex := strings.ToUpper(strconv.FormatUint(uint64(src.Port()), 16))
	for len(wantPortHex) < 4 {
		wantPortHex = "0" + wantPortHex
	}
	for _, p := range paths {
		if uid := scanProcFileForPort(p, wantPortHex, src.Addr().Unmap()); uid >= 0 {
			return uid
		}
	}
	return -1
}

func scanProcFileForPort(path, wantPortHex string, wantIP netip.Addr) int {
	f, err := os.Open(path)
	if err != nil {
		return -1
	}
	defer f.Close()

	scanner := bufio.NewScanner(f)
	first := true
	for scanner.Scan() {
		if first {
			first = false
			continue
		}
		fields := strings.Fields(scanner.Text())
		if len(fields) < 8 {
			continue
		}
		localHostHex, localPortHex, ok := strings.Cut(fields[1], ":")
		if !ok || !strings.EqualFold(localPortHex, wantPortHex) {
			continue
		}
		if wantIP.Is4() && len(localHostHex) == 8 {
			raw, err := hex.DecodeString(localHostHex)
			if err == nil && len(raw) == 4 {
				parsed := netip.AddrFrom4([4]byte{raw[3], raw[2], raw[1], raw[0]})
				if parsed != wantIP && !parsed.IsUnspecified() {
					continue
				}
			}
		}
		uid, err := strconv.Atoi(fields[7])
		if err == nil && uid >= 0 {
			return uid
		}
	}
	return -1
}

// PackTraffic matches Kotlin TrafficBitPacker.pack bit-for-bit:
// upper 32 bits = upload word, lower 32 bits = download word.
func PackTraffic(uploadBytes, downloadBytes int64) int64 {
	hi := uint64(encodeTrafficWord(uploadBytes))
	lo := uint64(encodeTrafficWord(downloadBytes))
	return int64((hi << 32) | lo)
}

func encodeTrafficWord(v int64) uint32 {
	if v <= 0 {
		return 0
	}
	const (
		mantissaMask = uint32(0x3FFFFFFF)
		t64K         = int64(65536)
		t1M          = int64(1048576)
		t256M        = int64(268435456)
	)
	shifts := [4]uint{0, 4, 8, 14}
	scale := uint32(3)
	switch {
	case v < t64K:
		scale = 0
	case v < t1M:
		scale = 1
	case v < t256M:
		scale = 2
	}
	shifted := uint64(v) >> shifts[scale]
	if shifted > uint64(mantissaMask) {
		shifted = uint64(mantissaMask)
	}
	return (scale << 30) | (uint32(shifted) & mantissaMask)
}
