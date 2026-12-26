/* SPDX-License-Identifier: Apache-2.0
 *
 * Copyright © 2017-2022 Jason A. Donenfeld <Jason@zx2c4.com>. All Rights Reserved.
 */

package main

// #cgo LDFLAGS: -llog
// #include <android/log.h>
import "C"

import (
	"fmt"
	"math"
	"net"
	"os"
	"os/signal"
	"runtime"
	"runtime/debug"
	"strings"
	"sync"
	"unsafe"

	"github.com/amnezia-vpn/amneziawg-go/v3/conn"
	"github.com/amnezia-vpn/amneziawg-go/v3/device"
	"github.com/amnezia-vpn/amneziawg-go/v3/ipc"
	"github.com/amnezia-vpn/amneziawg-go/v3/tun"
	"golang.org/x/sys/unix"
)

type AndroidLogger struct {
	level C.int
	tag   *C.char
}

func cstring(s string) *C.char {
	b, err := unix.BytePtrFromString(s)
	if err != nil {
		b := [1]C.char{}
		return &b[0]
	}
	return (*C.char)(unsafe.Pointer(b))
}

func (l AndroidLogger) Printf(format string, args ...interface{}) {
	C.__android_log_write(l.level, l.tag, cstring(fmt.Sprintf(format, args...)))
}

type TunnelHandle struct {
	device *device.Device
	uapi   net.Listener
}

var (
	tunnelHandlesMu sync.RWMutex
	tunnelHandles   map[int32]TunnelHandle
	lastErrorMu     sync.RWMutex
	lastError       string
)

func setLastError(msg string) {
	lastErrorMu.Lock()
	lastError = msg
	lastErrorMu.Unlock()
}

func getLastError() string {
	lastErrorMu.RLock()
	defer lastErrorMu.RUnlock()
	return lastError
}

func init() {
	tunnelHandles = make(map[int32]TunnelHandle)
	signals := make(chan os.Signal, 1)
	signal.Notify(signals, unix.SIGUSR2)
	go func() {
		buf := make([]byte, os.Getpagesize())
		for {
			select {
			case <-signals:
				n := runtime.Stack(buf, true)
				if n == len(buf) {
					n--
				}
				buf[n] = 0
				C.__android_log_write(C.ANDROID_LOG_ERROR, cstring("AmneziaWG/Stacktrace"), (*C.char)(unsafe.Pointer(&buf[0])))
			}
		}
	}()
}

//export awgTurnOn
func awgTurnOn(interfaceName string, tunFd int32, settings string) int32 {
	setLastError("")
	tag := cstring("AmneziaWG/" + interfaceName)
	logger := &device.Logger{
		Verbosef: AndroidLogger{level: C.ANDROID_LOG_DEBUG, tag: tag}.Printf,
		Errorf:   AndroidLogger{level: C.ANDROID_LOG_ERROR, tag: tag}.Printf,
	}

	tun, name, err := tun.CreateUnmonitoredTUNFromFD(int(tunFd))
	if err != nil {
		unix.Close(int(tunFd))
		logger.Errorf("CreateUnmonitoredTUNFromFD: %v", err)
		setLastError(fmt.Sprintf("CreateUnmonitoredTUNFromFD: %v", err))
		return -1
	}

	logger.Verbosef("Attaching to interface %v", name)
	device := device.NewDevice(tun, conn.NewStdNetBind(), logger)

	err = device.IpcSet(settings)
	if err != nil {
		// Владелец tunFd уже tun/device — закрываем device, без double-close fd.
		device.Close()
		logger.Errorf("IpcSet: %v", err)
		setLastError(fmt.Sprintf("IpcSet: %v", err))
		return -1
	}
	device.DisableSomeRoamingForBrokenMobileSemantics()

	var uapi net.Listener

	uapiFile, err := ipc.UAPIOpen(name)
	if err != nil {
		logger.Errorf("UAPIOpen: %v", err)
	} else {
		uapi, err = ipc.UAPIListen(name, uapiFile)
		if err != nil {
			uapiFile.Close()
			logger.Errorf("UAPIListen: %v", err)
		} else {
			go func() {
				for {
					conn, err := uapi.Accept()
					if err != nil {
						return
					}
					go device.IpcHandle(conn)
				}
			}()
		}
	}

	err = device.Up()
	if err != nil {
		logger.Errorf("Unable to bring up device: %v", err)
		setLastError(fmt.Sprintf("device up: %v", err))
		if uapi != nil {
			uapi.Close()
		} else if uapiFile != nil {
			uapiFile.Close()
		}
		device.Close()
		return -1
	}
	logger.Verbosef("Device started")

	tunnelHandlesMu.Lock()
	var i int32
	for i = 0; i < math.MaxInt32; i++ {
		if _, exists := tunnelHandles[i]; !exists {
			break
		}
	}
	if i == math.MaxInt32 {
		tunnelHandlesMu.Unlock()
		logger.Errorf("Unable to find empty handle")
		if uapi != nil {
			uapi.Close()
		} else if uapiFile != nil {
			uapiFile.Close()
		}
		device.Close()
		return -1
	}
	tunnelHandles[i] = TunnelHandle{device: device, uapi: uapi}
	tunnelHandlesMu.Unlock()
	return i
}

//export awgTurnOff
func awgTurnOff(tunnelHandle int32) {
	tunnelHandlesMu.Lock()
	handle, ok := tunnelHandles[tunnelHandle]
	if ok {
		delete(tunnelHandles, tunnelHandle)
	}
	tunnelHandlesMu.Unlock()
	if !ok {
		return
	}
	if handle.uapi != nil {
		handle.uapi.Close()
	}
	handle.device.Close()
}

//export awgRebind
// Новый исходный UDP-порт без остановки туннеля: штатная команда UAPI
// listen_port=0 закрывает сокеты и открывает их на случайном порту. Для
// оператора и ТСПУ это новый поток — так туннель выходит из-под режущего
// фильтра, который держится за старую пятёрку адресов и портов. Новые
// сокеты Java обязана снова защитить (awgGetSocketV4/V6 → protect).
func awgRebind(tunnelHandle int32) int32 {
	tunnelHandlesMu.RLock()
	handle, ok := tunnelHandles[tunnelHandle]
	tunnelHandlesMu.RUnlock()
	if !ok {
		return -1
	}
	if err := handle.device.IpcSet("listen_port=0\n"); err != nil {
		setLastError(fmt.Sprintf("rebind: %v", err))
		return -1
	}
	return 0
}

//export awgGetSocketV4
func awgGetSocketV4(tunnelHandle int32) int32 {
	tunnelHandlesMu.RLock()
	handle, ok := tunnelHandles[tunnelHandle]
	tunnelHandlesMu.RUnlock()
	if !ok {
		return -1
	}
	bind, _ := handle.device.Bind().(conn.PeekLookAtSocketFd)
	if bind == nil {
		return -1
	}
	fd, err := bind.PeekLookAtSocketFd4()
	if err != nil {
		return -1
	}
	return int32(fd)
}

//export awgGetSocketV6
func awgGetSocketV6(tunnelHandle int32) int32 {
	tunnelHandlesMu.RLock()
	handle, ok := tunnelHandles[tunnelHandle]
	tunnelHandlesMu.RUnlock()
	if !ok {
		return -1
	}
	bind, _ := handle.device.Bind().(conn.PeekLookAtSocketFd)
	if bind == nil {
		return -1
	}
	fd, err := bind.PeekLookAtSocketFd6()
	if err != nil {
		return -1
	}
	return int32(fd)
}

//export awgGetConfig
func awgGetConfig(tunnelHandle int32) *C.char {
	tunnelHandlesMu.RLock()
	handle, ok := tunnelHandles[tunnelHandle]
	tunnelHandlesMu.RUnlock()
	if !ok {
		return nil
	}
	settings, err := handle.device.IpcGet()
	if err != nil {
		return nil
	}
	return C.CString(settings)
}

//export awgVersion
func awgVersion() *C.char {
	info, ok := debug.ReadBuildInfo()
	if !ok {
		return C.CString("unknown")
	}
	for _, dep := range info.Deps {
		if dep.Path == "github.com/amnezia-vpn/amneziawg-go/v3" {
			parts := strings.Split(dep.Version, "-")
			if len(parts) == 3 && len(parts[2]) == 12 {
				return C.CString(parts[2][:7])
			}
			return C.CString(dep.Version)
		}
	}
	return C.CString("unknown")
}

//export awgLastError
func awgLastError() *C.char {
	return C.CString(getLastError())
}

func main() {}
