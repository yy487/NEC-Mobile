import UIKit

final class TouchDisplay: NECDisplayView {
    weak var session: PlayerSession?
    weak var controller: UIViewController?
    private lazy var pointer = GamePointer(self)
    private var shortcut = false
    var inputInUse: Bool { !points.isEmpty || hardwareMouse || pointer.captured || (session?.allButtons ?? 0) != 0 }
    func releasePointer() { pointer.release(); hoverPoint = nil }
    private var points: [ObjectIdentifier: CGPoint] = [:]
    private var originals: [ObjectIdentifier: CGPoint] = [:]
    private var primary: ObjectIdentifier?
    private var began: TimeInterval = 0
    private var fingers = 0
    private var moved = false
    private var dragging = false
    private var x = 0.0, y = 0.0, remainderX = 0.0, remainderY = 0.0
    private var direction = 0
    private var held = false
    private var hold: DispatchWorkItem?
    private var hoverPoint: CGPoint?
    private var hardwareMouse = false
    private var zoomStart: CGFloat = 1
    private var panStart = CGPoint.zero
    init(session: PlayerSession) {
        self.session = session; super.init(frame: .zero)
        magnification = 1
        isMultipleTouchEnabled = true; isUserInteractionEnabled = true
        session.display = self; session.cancelTouches = { [weak self] in self?.cancelInput() }
        addGestureRecognizer(UIHoverGestureRecognizer(target: self, action: #selector(hover(_:))))
    }
    required init?(coder: NSCoder) { return nil }
    override var canBecomeFirstResponder: Bool { true }
    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window != nil { _ = pointer; becomeFirstResponder() }
        else { releasePointer() }
    }
    func cancelInput() {
        releasePointer()
        hold?.cancel(); hold = nil
        if held { NECBridge.key(direction, down: false) }
        points.removeAll(); originals.removeAll(); primary = nil; fingers = 0; moved = false; dragging = false; direction = 0; held = false; x = 0; y = 0; remainderX = 0; remainderY = 0
        session?.hardwareButtons = 0; session?.gestureButtons = 0
        NECBridge.mouseX(0, y: 0, buttons: session?.mouseButtons ?? 0)
        hardwareMouse = false; hoverPoint = nil
    }
    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let session = session, session.interactive else { return }
        becomeFirstResponder()
        if session.mouseMode && touches.contains(where: { $0.type == .indirectPointer }) {
            let button = event?.buttonMask.contains(.secondary) == true ? 2 : 1
            if pointer.captured || pointer.capture(held: button) { return }
            hardwareMouse = true; hoverPoint = touches.first?.location(in: self)
            session.hardwareButtons = button
            session.sendMouse(); return
        }
        if points.isEmpty { cancelInput(); began = ProcessInfo.processInfo.systemUptime }
        for touch in touches { let id = ObjectIdentifier(touch), point = touch.location(in: self); points[id] = point; originals[id] = point; if primary == nil { primary = id }; fingers += 1 }
        if fingers > 1 {
            hold?.cancel()
            if held { NECBridge.key(direction, down: false); held = false }
            if dragging { session.gestureButtons = 0; NECBridge.mouseX(0, y: 0, buttons: session.mouseButtons); dragging = false; moved = true }
            if points.count == 2 { zoomStart = magnification; panStart = pan; originals = points }
        }
        else if session.mouseMode {
            let item = DispatchWorkItem { [weak self] in
                guard let self = self, let session = self.session, session.interactive, !self.points.isEmpty, self.fingers == 1, !self.moved else { return }
                self.dragging = true; session.gestureButtons = 1; NECBridge.mouseX(0, y: 0, buttons: session.mouseButtons | 1)
            }
            hold = item; DispatchQueue.main.asyncAfter(deadline: .now() + 0.35, execute: item)
        }
    }
    private func move(_ touch: UITouch) {
        guard let session = session, session.interactive else { cancelInput(); return }
        let id = ObjectIdentifier(touch), point = touch.location(in: self)
        guard let previous = points[id], let original = originals[id] else { return }
        if hypot(point.x - original.x, point.y - original.y) > 8 { moved = true }
        points[id] = point
        guard id == primary, fingers == 1 else { return }
        let speed = (session.mouseMode ? session.game.input.mouseSpeed : 1) / Double(max(1, magnification))
        let dx = Double(point.x - previous.x) * 640 / max(1, Double(bounds.width)) * speed
        let dy = Double(point.y - previous.y) * 400 / max(1, Double(bounds.height)) * speed
        if session.mouseMode {
            remainderX += dx; remainderY += dy; let mx = Int(remainderX), my = Int(remainderY); remainderX -= Double(mx); remainderY -= Double(my)
            NECBridge.mouseX(mx, y: my, buttons: session.mouseButtons | session.gestureButtons)
        } else {
            x = max(-48, min(48, x + dx)); y = max(-48, min(48, y + dy)); guard max(abs(x), abs(y)) >= 24 else { return }
            let codes = session.game.input.keypad ? [264, 258, 260, 262] : [273, 274, 276, 275]
            let code = abs(x) > abs(y) ? codes[x > 0 ? 3 : 2] : codes[y > 0 ? 1 : 0]
            guard code != direction else { return }
            if held { NECBridge.key(direction, down: false) }; held = false; direction = code
            NECBridge.key(code, down: true); NECBridge.key(code, down: false); hold?.cancel()
            let item = DispatchWorkItem { [weak self] in guard let self = self, self.session?.interactive == true, !self.points.isEmpty, self.fingers == 1 else { return }; self.held = true; NECBridge.key(self.direction, down: true) }
            hold = item; DispatchQueue.main.asyncAfter(deadline: .now() + 0.42, execute: item)
        }
    }
    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent?) {
        if pointer.captured && touches.contains(where: { $0.type == .indirectPointer }) { return }
        if hardwareMouse, let point = touches.first?.location(in: self), let old = hoverPoint {
            pointer.move(Double(point.x-old.x), Double(point.y-old.y)); hoverPoint = point; return
        }
        for touch in touches { move(touch) }
        guard points.count == 2, moved, let a = points.keys.first, let b = points.keys.first(where: { $0 != a }),
              let p = points[a], let q = points[b], let u = originals[a], let v = originals[b] else { return }
        let ratio = hypot(p.x - q.x, p.y - q.y) / max(1, hypot(u.x - v.x, u.y - v.y))
        magnification = min(5, max(1, zoomStart * ratio))
        func offset(_ now: CGFloat, _ start: CGFloat, _ center: CGFloat, _ previous: CGFloat) -> CGFloat {
            let limit = center * (magnification - 1)
            let result = now - center - (start - center - previous) * magnification / zoomStart
            return max(-limit, min(limit, result))
        }
        pan = CGPoint(x: offset((p.x + q.x)/2, (u.x + v.x)/2, bounds.midX, panStart.x),
                      y: offset((p.y + q.y)/2, (u.y + v.y)/2, bounds.midY, panStart.y))
        render()
    }
    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        guard let session = session else { cancelInput(); return }
        if touches.contains(where: { $0.type == .indirectPointer }) && session.mouseMode {
            if hardwareMouse { session.hardwareButtons = 0; session.sendMouse(); hardwareMouse = false; hoverPoint = nil }
            return
        }
        for touch in touches { move(touch); points.removeValue(forKey: ObjectIdentifier(touch)) }
        guard points.isEmpty else { return }
        hold?.cancel()
        if !moved && !dragging && ProcessInfo.processInfo.systemUptime - began <= 0.3 && session.interactive {
            if session.mouseMode { session.clickMouse(fingers > 1 ? 2 : 1) }
            else { let code = fingers > 1 ? (session.game.input.tap == 13 ? 32 : 13) : session.game.input.tap; NECBridge.key(code, down: true); NECBridge.key(code, down: false) }
        }
        cancelInput()
    }
    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        if pointer.captured && touches.allSatisfy({ $0.type == .indirectPointer }) { return }
        cancelInput()
    }
    @objc private func hover(_ recognizer: UIHoverGestureRecognizer) {
        let point = recognizer.location(in: self)
        if let previous = hoverPoint, !hardwareMouse, !pointer.captured, recognizer.state == .changed {
            pointer.move(Double(point.x - previous.x), Double(point.y - previous.y))
        }
        hoverPoint = recognizer.state == .ended ? nil : point
    }
    private func code(_ key: UIKey) -> Int? {
        let value = key.keyCode.rawValue
        if value >= 4 && value <= 29 { return Int(value) - 4 + 97 }
        if value >= 30 && value <= 38 { return Int(value) - 30 + 49 }
        if value >= 58 && value <= 69 { return Int(value) - 58 + 282 }
        if value >= 89 && value <= 97 { return Int(value) - 89 + 257 }
        let special: [Int: Int] = [39:48,40:13,41:27,42:8,43:9,44:32,79:275,80:276,81:274,82:273,98:256,224:306,225:304,226:308,228:305,229:303,230:307]
        if let code = special[Int(value)] { return code }
        return key.charactersIgnoringModifiers.lowercased().unicodeScalars.first.flatMap { $0.value >= 33 && $0.value <= 126 ? Int($0.value) : nil }
    }
    override func pressesBegan(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        guard session?.interactive == true else { super.pressesBegan(presses, with: event); return }
        for press in presses {
            guard let key = press.key, let code = code(key) else { continue }
            if code == 104 && key.modifierFlags.contains(.control) && session?.mouseMode == true {
                if !shortcut {
                    if pointer.captured { releasePointer() } else { pointer.capture() }
                    shortcut = true
                }
            } else { NECBridge.key(code, down: true) }
        }
    }
    override func pressesEnded(_ presses: Set<UIPress>, with event: UIPressesEvent?) {
        for press in presses {
            guard let key = press.key, let code = code(key) else { continue }
            if code == 104 && shortcut { shortcut = false } else { NECBridge.key(code, down: false) }
        }
    }
    override func pressesCancelled(_ presses: Set<UIPress>, with event: UIPressesEvent?) { shortcut = false; NECBridge.releaseKeys() }
}
