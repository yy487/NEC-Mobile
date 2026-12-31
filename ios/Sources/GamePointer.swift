import UIKit
import GameController

// UIKit remains responsible for touch and trackpads that only report
// pointer positions. With a relative mouse, route each event exactly once.
final class GamePointer: NSObject, UIPointerInteractionDelegate {
    private weak var surface: TouchDisplay?
    private var input: GCMouseInput?
    private var ignored = 0
    private var dx = 0.0, dy = 0.0
    private lazy var pointer = UIPointerInteraction(delegate: self)
    var captured: Bool { input != nil }

    init(_ surface: TouchDisplay) {
        self.surface = surface
        super.init()
        surface.addInteraction(pointer)
        NotificationCenter.default.addObserver(self, selector: #selector(disconnected(_:)), name: .GCMouseDidDisconnect, object: nil)
    }
    @objc private func disconnected(_ note: Notification) {
        if let mouse = note.object as? GCMouse, mouse.mouseInput === input { release() }
    }
    func pointerInteraction(_ interaction: UIPointerInteraction, styleFor region: UIPointerRegion) -> UIPointerStyle? {
        captured ? UIPointerStyle.hidden() : nil
    }
    @discardableResult func capture(held: Int = 0) -> Bool {
        guard !captured, let surface = surface, let session = surface.session,
              session.interactive, session.mouseMode, !session.toolsExpanded, !session.keyboardVisible,
              let mouse = (GCMouse.current ?? GCMouse.mice().first)?.mouseInput else { return false }
        input = mouse
        ignored = held
        dx = 0; dy = 0
        mouse.mouseMovedHandler = { [weak self] source, x, y in
            DispatchQueue.main.async {
                guard let self = self, self.input === source else { return }
                self.move(Double(x), -Double(y))
            }
        }
        attach(mouse.leftButton, mask: 1)
        attach(mouse.rightButton, mask: 2)
        attach(mouse.middleButton, mask: 4)
        session.pointerCaptured = true
        pointer.invalidate()
        surface.controller?.setNeedsUpdateOfPrefersPointerLocked()
        return true
    }
    private func attach(_ button: GCControllerButtonInput?, mask: Int) {
        button?.pressedChangedHandler = { [weak self, weak mouse = input] _, _, down in
            DispatchQueue.main.async {
                guard let self = self, let mouse = mouse, self.input === mouse,
                      let session = self.surface?.session, session.interactive else { return }
                if mask == 4 { if down { self.release() }; return }
                if self.ignored & mask != 0 {
                    if !down { self.ignored &= ~mask }
                    return
                }
                if down { session.hardwareButtons |= mask } else { session.hardwareButtons &= ~mask }
                session.sendMouse()
            }
        }
    }
    func move(_ x: Double, _ y: Double) {
        guard let view = surface, let session = view.session, session.interactive && session.mouseMode else { return }
        let speed = session.game.input.mouseSpeed / Double(max(1, view.magnification))
        dx += x * speed * 640 / max(1, Double(view.bounds.width))
        dy += y * speed * 400 / max(1, Double(view.bounds.height))
        guard dx.isFinite && dy.isFinite else { dx = 0; dy = 0; return }
        let mx = Int(max(-32767, min(32767, dx))), my = Int(max(-32767, min(32767, dy)))
        dx -= Double(mx); dy -= Double(my)
        if mx != 0 || my != 0 { session.sendMouse(mx, my) }
    }
    func release() {
        dx = 0; dy = 0
        guard let mouse = input else { return }
        input = nil
        mouse.mouseMovedHandler = nil
        mouse.leftButton.pressedChangedHandler = nil
        mouse.rightButton?.pressedChangedHandler = nil
        mouse.middleButton?.pressedChangedHandler = nil
        if let session = surface?.session {
            session.hardwareButtons = 0
            session.sendMouse()
            session.pointerCaptured = false
        }
        pointer.invalidate()
        surface?.controller?.setNeedsUpdateOfPrefersPointerLocked()
    }
}
