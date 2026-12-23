// Command resources builds the Windows icon, DPI manifest and file metadata.
// It is a build tool. The phone-facing process contains no resource compiler.
package main

import (
	"image"
	"image/color"
	"math"
	"os"

	"github.com/tc-hib/winres"
	"github.com/tc-hib/winres/version"
)

func check(err error) {
	if err != nil {
		panic(err)
	}
}

func icon(size int) image.Image {
	img := image.NewNRGBA(image.Rect(0, 0, size, size))
	for y := 0; y < size; y++ {
		for x := 0; x < size; x++ {
			var present, bloom int
			for dy := 0; dy < 4; dy++ {
				for dx := 0; dx < 4; dx++ {
					u := (float64(x)+(float64(dx)+.5)/4)/float64(size) - .5
					v := (float64(y)+(float64(dy)+.5)/4)/float64(size) - .5
					if math.Hypot(max(0, math.Abs(u)-.265), max(0, math.Abs(v)-.265)) > .23 {
						continue
					}
					present++
					for b := 0; b < 4; b++ {
						sin, cos := math.Sincos(float64(b)*math.Pi/4 + .15)
						if math.Hypot(max(0, math.Abs(u*cos+v*sin)-.275), u*sin-v*cos) < .068 {
							bloom++
							break
						}
					}
				}
			}
			if present > 0 {
				mix := func(target int) uint8 { return uint8(16 + (target-16)*bloom/present) }
				img.SetNRGBA(x, y, color.NRGBA{R: mix(232), G: mix(120), B: mix(208), A: uint8(255 * present / 16)})
			}
		}
	}
	return img
}

func main() {
	var resources winres.ResourceSet
	notices, err := os.ReadFile("THIRD_PARTY_NOTICES.txt")
	check(err)
	check(resources.Set(winres.RT_RCDATA, winres.Name("THIRD_PARTY_NOTICES"), 0, notices))
	resources.SetManifest(winres.AppManifest{
		Description: "Agent 小屏", Compatibility: winres.Win10AndAbove, ExecutionLevel: winres.AsInvoker,
		DPIAwareness: winres.DPIPerMonitorV2, LongPathAware: true, UseCommonControlsV6: true,
	})
	images := []image.Image{}
	for _, n := range []int{256, 128, 64, 48, 32, 24, 20, 16} {
		images = append(images, icon(n))
	}
	appIcon, err := winres.NewIconFromImages(images)
	check(err)
	check(resources.SetIcon(winres.ID(1), appIcon))
	info := version.Info{}
	info.SetFileVersion("1.0.0.0")
	info.SetProductVersion("1.0.0.0")
	check(info.Set(0x804, version.ProductName, "Agent 小屏"))
	check(info.Set(0x804, version.FileDescription, "Agent 小屏 · Glance 手机小组件"))
	check(info.Set(0x804, version.OriginalFilename, "AgentScreen.exe"))
	resources.SetVersionInfo(info)
	f, err := os.Create("rsrc_windows_amd64.syso")
	check(err)
	check(resources.WriteObject(f, winres.ArchAMD64))
	check(f.Close())
}
