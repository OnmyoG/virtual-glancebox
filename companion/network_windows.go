package main

import (
	"net/netip"
	"sort"
	"strings"
	"unsafe"

	"golang.org/x/sys/windows"
)

type adapter struct {
	name  string
	ip    string
	score int
	// Set only for non-private addresses on an active physical WLAN.
	onLink netip.Prefix
}

var overlayRange = netip.MustParsePrefix("100.64.0.0/10")

func overlayIP(ip string) bool {
	addr, err := netip.ParseAddr(ip)
	return err == nil && overlayRange.Contains(addr)
}

func localWiFiPrefix(ip netip.Addr, bits int, wifi bool) netip.Prefix {
	if !wifi || !ip.Is4() || !ip.IsGlobalUnicast() || ip.As4()[0] == 0 || ip.As4()[0] >= 224 ||
		bits < 16 || bits > 30 {
		return netip.Prefix{}
	}
	return netip.PrefixFrom(ip, bits).Masked()
}

// One WLAN may route several /24s. Keep the same bounded /16 scope on
// both ends, without binding the QR or the listener to a phone's DHCP lease.
func (a adapter) wifiPeers(ip netip.Addr) netip.Prefix {
	if !a.onLink.IsValid() || localWiFiPrefix(ip, a.onLink.Bits(), true) != a.onLink {
		return netip.Prefix{}
	}
	return netip.PrefixFrom(ip, 16).Masked()
}

// Keep a single explicit IPv4 listener. Prefer physical Wi-Fi, then wired LAN
// with a gateway. Virtual adapters remain available for deliberate selection.
func networks() []adapter {
	n := uint32(15000)
	var buf []byte
	const flags = windows.GAA_FLAG_SKIP_ANYCAST | windows.GAA_FLAG_SKIP_MULTICAST | windows.GAA_FLAG_SKIP_DNS_SERVER | windows.GAA_FLAG_INCLUDE_GATEWAYS
	for {
		if n == 0 || n > 8<<20 {
			return nil
		}
		buf = make([]byte, n)
		err := windows.GetAdaptersAddresses(windows.AF_INET, flags, 0, (*windows.IpAdapterAddresses)(unsafe.Pointer(&buf[0])), &n)
		if err == windows.ERROR_BUFFER_OVERFLOW {
			continue
		}
		if err != nil {
			return nil
		}
		break
	}
	var out []adapter
	for a := (*windows.IpAdapterAddresses)(unsafe.Pointer(&buf[0])); a != nil; a = a.Next {
		if a.OperStatus != windows.IfOperStatusUp {
			continue
		}
		name := windows.UTF16PtrToString(a.FriendlyName)
		desc := strings.ToLower(windows.UTF16PtrToString(a.Description))
		score := 0
		if a.FirstGatewayAddress != nil {
			score += 40
		}
		if a.IfType == windows.IF_TYPE_IEEE80211 {
			score += 30
		}
		if a.IfType == windows.IF_TYPE_ETHERNET_CSMACD {
			score += 20
		}
		for _, str := range []string{"virtual", "vmware", "loopback", "tunnel", "wireguard", "tap-", "vpn", "tailscale", "hyper-v", "wsl", "wintun", "ngnclient"} {
			if strings.Contains(desc, str) {
				score -= 65
				break
			}
		}
		for unicast := a.FirstUnicastAddress; unicast != nil; unicast = unicast.Next {
			ip, ok := netip.AddrFromSlice(unicast.Address.IP().To4())
			if !ok || !ip.Is4() {
				continue
			}
			item := adapter{name: name, ip: ip.String(), score: score}
			if !ip.IsPrivate() && !overlayRange.Contains(ip) {
				item.onLink = localWiFiPrefix(ip, int(unicast.OnLinkPrefixLength), a.IfType == windows.IF_TYPE_IEEE80211 && score >= 0)
				if !item.onLink.IsValid() {
					continue
				}
			}
			out = append(out, item)
		}
	}
	sort.SliceStable(out, func(i, j int) bool { return out[i].score > out[j].score })
	return out
}

func chooseNetwork(items []adapter, wanted string) (adapter, bool) {
	if wanted != "" {
		for _, a := range items {
			if a.ip == wanted {
				return a, true
			}
		}
	} else {
		for _, a := range items {
			// Never implicitly select shared address space or overlay networks.
			if !overlayIP(a.ip) && a.score >= 0 {
				return a, true
			}
		}
	}
	return adapter{}, false
}
