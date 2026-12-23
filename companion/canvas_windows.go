package main

import (
	"errors"
	"math"
	"unsafe"

	"golang.org/x/sys/windows"
)

// A top-down 32-bit DIB keeps QR modules pixel-aligned and provides a single,
// flicker-free blit when the connection status changes. Text uses system fonts.
var (
	user         = windows.NewLazySystemDLL("user32.dll")
	gdi          = windows.NewLazySystemDLL("gdi32.dll")
	createDC     = gdi.NewProc("CreateCompatibleDC")
	createDIB    = gdi.NewProc("CreateDIBSection")
	selectObject = gdi.NewProc("SelectObject")
	deleteObject = gdi.NewProc("DeleteObject")
	deleteDC     = gdi.NewProc("DeleteDC")
	createFont   = gdi.NewProc("CreateFontW")
	setTextColor = gdi.NewProc("SetTextColor")
	setBkMode    = gdi.NewProc("SetBkMode")
	drawText     = user.NewProc("DrawTextW")
	bitBlt       = gdi.NewProc("BitBlt")
	flushGDI     = gdi.NewProc("GdiFlush")
)

type rect struct{ left, top, right, bottom int32 }
type box struct{ x, y, w, h int }

func (b box) has(x, y int) bool { return x >= b.x && y >= b.y && x < b.x+b.w && y < b.y+b.h }

type bitmapHeader struct {
	size                     uint32
	width, height            int32
	planes, bits             uint16
	compression, sizeImage   uint32
	xResolution, yResolution int32
	used, important          uint32
}

type canvas struct {
	dc, bitmap, original uintptr
	pixels               []uint32
	width, height        int
	scale                float64
}

func wide(s string) *uint16 { p, _ := windows.UTF16PtrFromString(s); return p }
func newCanvas(width, height int) (*canvas, error) {
	if width < 1 || height < 1 || width > 8192 || height > 8192 {
		return nil, errors.New("invalid surface size")
	}
	dc, _, err := createDC.Call(0)
	if dc == 0 {
		return nil, err
	}
	hdr := bitmapHeader{size: 40, width: int32(width), height: -int32(height), planes: 1, bits: 32}
	var bits *uint32
	bitmap, _, err := createDIB.Call(dc, uintptr(unsafe.Pointer(&hdr)), 0, uintptr(unsafe.Pointer(&bits)), 0, 0)
	if bitmap == 0 || bits == nil {
		deleteDC.Call(dc)
		return nil, err
	}
	old, _, _ := selectObject.Call(dc, bitmap)
	setBkMode.Call(dc, 1)
	return &canvas{dc: dc, bitmap: bitmap, original: old, pixels: unsafe.Slice(bits, width*height), width: width, height: height, scale: float64(width) / windowWidth}, nil
}
func (c *canvas) close() {
	selectObject.Call(c.dc, c.original)
	deleteObject.Call(c.bitmap)
	deleteDC.Call(c.dc)
}
func (c *canvas) blit(dc uintptr) {
	bitBlt.Call(dc, 0, 0, uintptr(c.width), uintptr(c.height), c.dc, 0, 0, 0xcc0020)
}
func (c *canvas) px(v int) int { return int(math.Round(float64(v) * c.scale)) }
func (c *canvas) area(b box) rect {
	return rect{int32(c.px(b.x)), int32(c.px(b.y)), int32(c.px(b.x + b.w)), int32(c.px(b.y + b.h))}
}
func (c *canvas) fill(col uint32) {
	for i := range c.pixels {
		c.pixels[i] = col
	}
}
func (c *canvas) color(x, y int, col uint32, alpha float64) {
	if alpha <= 0 || x < 0 || x >= c.width || y < 0 || y >= c.height {
		return
	}
	i := y*c.width + x
	if alpha >= 1 {
		c.pixels[i] = col
		return
	}
	a := uint32(alpha * 256)
	prev := c.pixels[i]
	rb := ((prev&0xff00ff)*(256-a) + (col&0xff00ff)*a) >> 8 & 0xff00ff
	g := ((prev&0xff00)*(256-a) + (col&0xff00)*a) >> 8 & 0xff00
	c.pixels[i] = rb | g
}
func (c *canvas) round(b box, r int, col uint32) {
	a := c.area(b)
	radius := min(float64(r)*c.scale, float64(a.right-a.left)/2, float64(a.bottom-a.top)/2)
	for y := int(a.top); y < int(a.bottom); y++ {
		dy := max(0, radius-float64(min(y-int(a.top), int(a.bottom)-1-y))-.5)
		for x := int(a.left); x < int(a.right); x++ {
			dx := max(0, radius-float64(min(x-int(a.left), int(a.right)-1-x))-.5)
			alpha := 1.0
			if dx > 0 && dy > 0 {
				alpha = radius + .5 - math.Hypot(dx, dy)
			}
			c.color(x, y, col, alpha)
		}
	}
}
func (c *canvas) dot(x, y, r int, col uint32) { c.round(box{x - r, y - r, r * 2, r * 2}, r, col) }
func (c *canvas) line(x1, y1, x2, y2 int, width float64, col uint32) {
	ax, ay := float64(x1)*c.scale, float64(y1)*c.scale
	bx, by := float64(x2)*c.scale, float64(y2)*c.scale
	vx, vy := bx-ax, by-ay
	rr := width*c.scale/2 + .5
	for y := int(min(ay, by) - rr); float64(y) < max(ay, by)+rr; y++ {
		for x := int(min(ax, bx) - rr); float64(x) < max(ax, bx)+rr; x++ {
			dx, dy := float64(x)+.5-ax, float64(y)+.5-ay
			t := max(0, min(1, (dx*vx+dy*vy)/(vx*vx+vy*vy)))
			c.color(x, y, col, rr-math.Hypot(dx-t*vx, dy-t*vy))
		}
	}
}
func (c *canvas) star(x, y, r int, col uint32) {
	for i := 0; i < 4; i++ {
		sn, cs := math.Sincos(.15 + float64(i)*math.Pi/4)
		dx, dy := int(math.Round(cs*float64(r))), int(math.Round(sn*float64(r)))
		c.line(x-dx, y-dy, x+dx, y+dy, float64(r)*.48, col)
	}
}

// The QR generator includes its own four-module quiet zone. All modules have
// a whole number of screen pixels, including at 125% and 150% desktop scale.
func (c *canvas) qr(b box, grid [][]bool) {
	if len(grid) == 0 {
		return
	}
	inner := c.px(min(b.w, b.h) - 8)
	pitch := inner / len(grid)
	x0 := c.px(b.x) + (c.px(b.w)-pitch*len(grid))/2
	y0 := c.px(b.y) + (c.px(b.h)-pitch*len(grid))/2
	for y, row := range grid {
		for x, on := range row {
			if !on {
				continue
			}
			for dy := 0; dy < pitch; dy++ {
				for dx := 0; dx < pitch; dx++ {
					c.color(x0+x*pitch+dx, y0+y*pitch+dy, 0x101010, 1)
				}
			}
		}
	}
}

func (c *canvas) label(b box, txt string, size, weight int, col uint32, center bool) {
	face := "Microsoft YaHei UI"
	if len(txt) == 0 {
		return
	}
	if txt == "all set." || txt == "on it." || txt == "link lost." {
		face = "Segoe UI"
	}
	font, _, _ := createFont.Call(uintptr(-c.px(size)), 0, 0, 0, uintptr(weight), 0, 0, 0, 1, 0, 0, 4, 0, uintptr(unsafe.Pointer(wide(face))))
	old, _, _ := selectObject.Call(c.dc, font)
	r := c.area(b)
	setTextColor.Call(c.dc, uintptr(((col&255)<<16)|(col&0xff00)|((col>>16)&255)))
	flags := uintptr(0x20 | 0x04 | 0x0800 | 0x8000)
	if center {
		flags |= 1
	}
	drawText.Call(c.dc, uintptr(unsafe.Pointer(wide(txt))), ^uintptr(0), uintptr(unsafe.Pointer(&r)), flags)
	selectObject.Call(c.dc, old)
	deleteObject.Call(font)
}
