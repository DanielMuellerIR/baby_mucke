#!/usr/bin/env swift
// Baut den GitHub-Social-Banner / README-Hero (1280x640 pt, 2x Retina = 2560x1280 px):
// Icon links, Titel/Untertitel/Tagline rechts. Bewusst sehr aehnlich zur Mac-App
// „Mucke, Baby!" gehalten. Nativ via AppKit/CoreGraphics, keine Abhaengigkeiten.
//
// Aufruf:
//   swift make-banner.swift [--lang de|en] [--] [ICON_PNG] [OUT_PNG]
// Defaults:
//   --lang de: ../BabyMucke/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png -> social-baby-mucke.png
//   --lang en: ../BabyMucke/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png -> social-baby-mucke-en.png
import AppKit

enum BannerLanguage: String {
    case de
    case en

    var subtitle: String {
        switch self {
        case .de: return "Webradio für iPhone und Android"
        case .en: return "Internet radio for iPhone and Android"
        }
    }

    var tagline: String {
        switch self {
        case .de: return "Songtitel · Verlauf · Titelsuche bei Apple Music & Spotify"
        case .en: return "Live titles · Play history · Apple Music & Spotify lookup"
        }
    }

    var defaultOutput: String {
        switch self {
        case .de: return "social-baby-mucke.png"
        case .en: return "social-baby-mucke-en.png"
        }
    }
}

func fail(_ message: String) -> Never {
    FileHandle.standardError.write("\(message)\n".data(using: .utf8)!)
    exit(1)
}

var language: BannerLanguage = .de
var positional: [String] = []
var parseOptions = true
var idx = 1
let args = CommandLine.arguments
while idx < args.count {
    let arg = args[idx]
    if parseOptions && arg == "--" {
        parseOptions = false
        idx += 1
    } else if parseOptions && arg == "--lang" {
        guard idx + 1 < args.count, let parsed = BannerLanguage(rawValue: args[idx + 1]) else {
            fail("Ungueltige Sprache fuer --lang (erwartet: de oder en)")
        }
        language = parsed
        idx += 2
    } else if parseOptions && arg.hasPrefix("--lang=") {
        let value = String(arg.dropFirst("--lang=".count))
        guard let parsed = BannerLanguage(rawValue: value) else {
            fail("Ungueltige Sprache fuer --lang (erwartet: de oder en)")
        }
        language = parsed
        idx += 1
    } else if parseOptions && arg.hasPrefix("-") {
        fail("Unbekannte Option: \(arg)")
    } else {
        positional.append(arg)
        idx += 1
    }
}

guard positional.count <= 2 else {
    fail("Zu viele Argumente (erwartet: [--lang de|en] [--] [ICON_PNG] [OUT_PNG])")
}

let iconPath = positional.count > 0 ? positional[0] : "../BabyMucke/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png"
let outPath  = positional.count > 1 ? positional[1] : language.defaultOutput

let iconURL = URL(fileURLWithPath: iconPath).standardizedFileURL.resolvingSymlinksInPath()
let outURL  = URL(fileURLWithPath: outPath).standardizedFileURL.resolvingSymlinksInPath()
func sameFileIdentity(_ lhs: URL, _ rhs: URL) -> Bool {
    if lhs == rhs { return true }
    guard let lhsID = try? lhs.resourceValues(forKeys: [.fileResourceIdentifierKey]).fileResourceIdentifier,
          let rhsID = try? rhs.resourceValues(forKeys: [.fileResourceIdentifierKey]).fileResourceIdentifier else {
        return false
    }
    return lhsID.isEqual(rhsID)
}
if sameFileIdentity(iconURL, outURL) {
    fail("Eingabe-Icon und Ausgabedatei duerfen nicht identisch sein: \(outPath)")
}

guard let icon = NSImage(contentsOfFile: iconPath) else {
    fail("Icon nicht lesbar: \(iconPath)")
}

let W = 1280.0, H = 640.0
let scale = 2.0
guard let rep = NSBitmapImageRep(
    bitmapDataPlanes: nil,
    pixelsWide: Int(W * scale),
    pixelsHigh: Int(H * scale),
    bitsPerSample: 8,
    samplesPerPixel: 4,
    hasAlpha: true,
    isPlanar: false,
    colorSpaceName: .calibratedRGB,
    bytesPerRow: 0,
    bitsPerPixel: 0
) else {
    fail("Bitmap-Kontext konnte nicht erstellt werden")
}
rep.size = NSSize(width: W, height: H)
guard let ctx = NSGraphicsContext(bitmapImageRep: rep) else {
    fail("Grafik-Kontext konnte nicht erstellt werden")
}

NSGraphicsContext.saveGraphicsState()
NSGraphicsContext.current = ctx

// --- Hintergrund: diagonaler dunkler Verlauf (oben-links heller -> unten-rechts fast schwarz)
let bg = NSGradient(colors: [
    NSColor(srgbRed: 0.13, green: 0.14, blue: 0.18, alpha: 1),
    NSColor(srgbRed: 0.05, green: 0.05, blue: 0.07, alpha: 1),
])!
bg.draw(in: NSRect(x: 0, y: 0, width: W, height: H), angle: -55)

// --- Icon links, vertikal zentriert
let iconSize = 280.0
let iconX = 70.0
let iconY = (H - iconSize) / 2
let frame = NSRect(x: iconX, y: iconY, width: iconSize, height: iconSize)
NSGraphicsContext.saveGraphicsState()
NSBezierPath(roundedRect: frame, xRadius: 60, yRadius: 60).addClip()
icon.draw(in: frame)
NSGraphicsContext.restoreGraphicsState()

// --- Textblock rechts
let textX = iconX + iconSize + 70.0   // = 420

func draw(_ s: String, font: NSFont, color: NSColor, topY: CGFloat) {
    // topY = Abstand der Textoberkante von der OBERKANTE des Banners.
    let attrs: [NSAttributedString.Key: Any] = [.font: font, .foregroundColor: color]
    let str = NSAttributedString(string: s, attributes: attrs)
    let lineH = font.ascender - font.descender
    // AppKit-Origin ist unten-links -> Baseline-Punkt von oben her umrechnen.
    let y = H - topY - lineH
    str.draw(at: NSPoint(x: textX, y: y))
}

// Titel separat mit etwas Kerning nach dem Komma — sonst klebt ", M" zusammen.
let titleStr = "Baby, Mucke!"
let titleFont = NSFont.systemFont(ofSize: 82, weight: .bold)
let title = NSMutableAttributedString(
    string: titleStr,
    attributes: [.font: titleFont, .foregroundColor: NSColor.white])
if let r = titleStr.range(of: ",") {
    title.addAttribute(.kern, value: 12.0, range: NSRange(r, in: titleStr))
}
let titleLineH = titleFont.ascender - titleFont.descender
title.draw(at: NSPoint(x: textX, y: H - 180 - titleLineH))
draw(language.subtitle,
     font: .systemFont(ofSize: 36, weight: .regular),
     color: NSColor(srgbRed: 0.80, green: 0.82, blue: 0.86, alpha: 1),
     topY: 300)
draw(language.tagline,
     font: .systemFont(ofSize: 26, weight: .medium),
     color: NSColor(srgbRed: 0.21, green: 0.90, blue: 1.0, alpha: 1),  // Black-MIDI-Cyan
     topY: 376)

NSGraphicsContext.restoreGraphicsState()

// --- als PNG schreiben
guard let png = rep.representation(using: .png, properties: [:]) else {
    fail("PNG-Erzeugung fehlgeschlagen")
}
do {
    try png.write(to: URL(fileURLWithPath: outPath))
} catch {
    fail("Schreiben fehlgeschlagen (\(outPath)): \(error.localizedDescription)")
}
print("geschrieben: \(outPath)")
