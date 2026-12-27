// Finds a window and clicks on it, for macos.py: mac window NAME | mac click X Y
import CoreGraphics
import Foundation

let words = CommandLine.arguments
if words[1] == "window" {
    let windows = CGWindowListCopyWindowInfo([.optionOnScreenOnly], kCGNullWindowID) as? [[String: Any]] ?? []
    for window in windows where window[kCGWindowOwnerName as String] as? String == words[2] {
        guard let bounds = window[kCGWindowBounds as String] as? [String: Double], bounds["Width"]! > 200 else { continue }
        print(Int(bounds["X"]!), Int(bounds["Y"]!), Int(bounds["Width"]!), Int(bounds["Height"]!))
        exit(0)
    }
    exit(1)
}
let point = CGPoint(x: Double(words[2])!, y: Double(words[3])!)
for type in [CGEventType.mouseMoved, .leftMouseDown, .leftMouseUp] {
    CGEvent(mouseEventSource: nil, mouseType: type, mouseCursorPosition: point, mouseButton: .left)?.post(tap: .cghidEventTap)
    usleep(150_000)
}
