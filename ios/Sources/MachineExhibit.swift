import SwiftUI
import SceneKit

struct MachineExhibit: View {
    @State private var machine: Int
    @State private var cabinet = false
    @State private var reset = 0
    @State private var status = "轻点电源、软驱或键帽"
    init(platform: Int) { _machine = State(initialValue: platform) }
    var body: some View {
        VStack(spacing: 12) {
            Picker("展品", selection: $machine) {
                Text("PC-9801VM2").tag(98); Text("PC-8801mkIISR Model 30").tag(88)
            }.pickerStyle(.segmented).padding(.horizontal)
            ExhibitScene(machine: machine, cabinet: cabinet, reset: reset, status: $status)
                .id(machine).background(necBackground).clipShape(RoundedRectangle(cornerRadius: 16))
            Text(status).font(.callout).foregroundColor(necAccent).lineLimit(2)
            HStack {
                Toggle("仅看主机", isOn: $cabinet)
                Spacer()
                Button("复位视角") { reset += 1 }.buttonStyle(.bordered)
            }.padding(.horizontal)
            Text("单指旋转，双指缩放。点软驱拨杆弹盘，点露出的磁盘插回。").font(.caption).foregroundColor(.secondary)
        }.padding(.vertical).navigationTitle("实机展厅").navigationBarTitleDisplayMode(.inline)
            .onChange(of: machine) { _ in status = "轻点电源、软驱或键帽" }
    }
}

private struct ExhibitScene: UIViewRepresentable {
    let machine: Int
    let cabinet: Bool
    let reset: Int
    @Binding var status: String
    func makeUIView(context: Context) -> ExhibitView {
        let view = ExhibitView(frame: .zero)
        view.feedback = { status = $0 }
        view.load(machine)
        return view
    }
    func updateUIView(_ view: ExhibitView, context: Context) { view.configure(cabinet: cabinet, reset: reset) }
}

private final class ExhibitView: SCNView {
    var feedback: ((String) -> Void)?
    private let orbit = SCNNode(), lens = SCNNode(), peripherals = SCNNode()
    private var parts = [Int:[SCNNode]](), legends = [String]()
    private var platform = 98, resetID = -1
    private var power = false, cabinet = false, ejected = [false,false]
    private var typed = ""
    private var focus = SCNVector3Zero
    private var zoom: Double = 1
    private var pinchAnchor: SCNVector3?

    func load(_ machine: Int) {
        platform = machine
        let scene = SCNScene()
        self.scene = scene
        backgroundColor = UIColor(red: 0.072, green: 0.107, blue: 0.13, alpha: 1)
        antialiasingMode = .multisampling4X
        let root = scene.rootNode
        root.addChildNode(orbit); root.addChildNode(peripherals)
        lens.camera = SCNCamera(); lens.camera?.usesOrthographicProjection = true
        lens.camera?.zNear = 0.05; lens.camera?.zFar = 80; lens.position = SCNVector3(0,0,10)
        orbit.addChildNode(lens); pointOfView = lens
        let key = SCNNode(); key.light = SCNLight(); key.light?.type = .directional
        key.eulerAngles = SCNVector3(-0.9,-0.55,0); key.light?.intensity = 850
        key.light?.castsShadow = true; key.light?.shadowRadius = 7
        key.light?.shadowColor = UIColor.black.withAlphaComponent(0.5)
        key.light?.orthographicScale = 5
        root.addChildNode(key)
        let ambient = SCNNode(); ambient.light = SCNLight(); ambient.light?.type = .ambient; ambient.light?.intensity = 660
        root.addChildNode(ambient)
        let folder = LibraryFiles.assets.appendingPathComponent("museum/pc\(machine)")
        func strings(_ ext: String) -> [String] {
            (try? String(contentsOf: folder.appendingPathExtension(ext), encoding: .utf8).components(separatedBy: "\n")) ?? []
        }
        legends = strings("keys")
        let atlas = lettering(strings("labels"))
        guard let bytes = try? Data(contentsOf: folder.appendingPathExtension("mesh"), options: .mappedIfSafe), bytes.count >= 16 else { return }
        let hinges = (0..<4).map { Float(bitPattern: Binary.u32(bytes, $0*4)) }
        var at = 16
        while bytes.count - at >= 16 {
            let part = Int(Binary.u32(bytes, at)), surface = Int(Binary.u32(bytes, at+4))
            let extra = Binary.u32(bytes, at+8) == 1, count = Int(Binary.u32(bytes, at+12))
            at += 16
            guard count > 0, count % 3 == 0, count * 48 <= bytes.count - at else { return }
            let data = bytes.subdata(in: at..<(at+count*48)); at += data.count
            func source(_ semantic: SCNGeometrySource.Semantic, _ components: Int, _ offset: Int) -> SCNGeometrySource {
                SCNGeometrySource(data: data, semantic: semantic, vectorCount: count, usesFloatComponents: true,
                                  componentsPerVector: components, bytesPerComponent: 4, dataOffset: offset, dataStride: 48)
            }
            let sources = [source(.vertex,3,0),source(.normal,3,12),source(.color,4,24),source(.texcoord,2,40)]
            let element = SCNGeometryElement(indices: (0..<count).map { Int32($0) }, primitiveType: .triangles)
            let geometry = SCNGeometry(sources: sources, elements: [element])
            let material = SCNMaterial(); material.isDoubleSided = true
            material.diffuse.contents = UIColor.white
            material.lightingModel = .blinn; material.specular.contents = UIColor(white: 0.12, alpha: 1)
            let node = SCNNode(geometry: geometry); node.name = String(part)
            if surface == 1 {
                material.diffuse.contents = atlas; material.lightingModel = .constant
                material.transparencyMode = .aOne; material.blendMode = .alpha
                material.writesToDepthBuffer = false; node.renderingOrder = 2; node.castsShadow = false
            } else if surface == 2 {
                material.lightingModel = .constant
                material.diffuse.contents = UIColor.black
            } else if surface == 3 { node.castsShadow = false }
            geometry.materials = [material]
            if part == 22 || part == 23 {
                let i = (part - 22)*2
                node.pivot = SCNMatrix4MakeTranslation(hinges[i],hinges[i+1],0)
                node.position = SCNVector3(hinges[i],hinges[i+1],0)
            }
            parts[part,default: []].append(node)
            (extra ? peripherals : root).addChildNode(node)
        }
        addGestureRecognizer(UIPanGestureRecognizer(target: self, action: #selector(turn(_:))))
        addGestureRecognizer(UIPinchGestureRecognizer(target: self, action: #selector(pinched(_:))))
        addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(activate(_:))))
        updateDisplay()
    }
    private func lettering(_ values: [String]) -> UIImage {
        let format = UIGraphicsImageRendererFormat(); format.scale = 1
        return UIGraphicsImageRenderer(size: CGSize(width: 1024,height: 1024), format: format).image { _ in
            for (i, label) in values.enumerated() where !label.isEmpty {
                let word = label as NSString
                let width = word.size(withAttributes: [.font: UIFont.boldSystemFont(ofSize: 36)]).width
                let font = UIFont.boldSystemFont(ofSize: 36 * min(1,119/max(1,width)))
                let size = word.size(withAttributes: [.font:font])
                let position = CGPoint(x: CGFloat(i%8)*128 + (128-size.width)/2, y: CGFloat(i/8)*48 + (48-size.height)/2)
                word.draw(at: position, withAttributes: [.font:font,.foregroundColor:UIColor.white])
            }
        }
    }
    private func updateDisplay() {
        let format = UIGraphicsImageRendererFormat(); format.scale = 1
        let frame = UIGraphicsImageRenderer(size: CGSize(width: 640,height: 400), format: format).image { context in
            UIColor(red: 0.04, green: 0.09, blue: 0.10, alpha: 1).setFill()
            context.fill(CGRect(x: 0,y: 0,width: 640,height: 400))
            guard power else { return }
            let mode = platform == 88 ? "PC-8801mkIISR" : "PC-9801VM2"
            let drives = ejected.enumerated().map { "DRIVE \($0.offset+1)     " + ($0.element ? "EJECTED" : "READY") }.joined(separator: "\n")
            let text = "\(mode)\n\nNEC PERSONAL COMPUTER\n\n\(drives)\n\n> \(typed)_"
            (text as NSString).draw(in: CGRect(x: 34,y: 34,width: 575,height: 340), withAttributes: [
                .font:UIFont.monospacedSystemFont(ofSize: 26, weight: .medium),.foregroundColor:UIColor(red: 0.63, green: 1, blue: 0.78, alpha: 1)])
            UIColor.black.withAlphaComponent(0.16).setFill()
            for y in stride(from: 0, to: 400, by: 3) { context.fill(CGRect(x: 0,y: CGFloat(y),width: 640,height: 1)) }
        }
        for node in parts[44] ?? [] { node.geometry?.firstMaterial?.emission.contents = frame }
        for id in [41,32,33] {
            let active = power && (id == 41 || !ejected[id-32])
            for node in parts[id] ?? [] { node.geometry?.firstMaterial?.emission.contents = active ? (id == 41 ? UIColor.green : UIColor.orange) : UIColor.black }
        }
    }
    func configure(cabinet: Bool, reset: Int) {
        guard cabinet != self.cabinet || resetID != reset else { return }
        resetID = reset; self.cabinet = cabinet; peripherals.isHidden = cabinet
        focus = SCNVector3(0,cabinet ? 0.53 : 1.3,cabinet ? 0 : 0.45)
        orbit.position = focus; orbit.eulerAngles = SCNVector3(-0.28,0.24,0)
        zoom = 1; frameView()
    }
    override func layoutSubviews() { super.layoutSubviews(); frameView() }
    private func frameView() {
        let ratio = Double(bounds.height / max(1,bounds.width))
        lens.camera?.orthographicScale = max(cabinet ? 2.6 : 4.25, 4.65 * ratio) / zoom
    }
    @objc private func turn(_ gesture: UIPanGestureRecognizer) {
        guard gesture.numberOfTouches == 1 else { return }
        let d = gesture.translation(in: self); gesture.setTranslation(.zero, in: self)
        var angles = orbit.eulerAngles
        angles.y -= Float(d.x) * 0.009
        angles.x = min(-0.02, max(-1.46, angles.x - Float(d.y) * 0.009))
        orbit.eulerAngles = angles
    }
    @objc private func pinched(_ gesture: UIPinchGestureRecognizer) {
        let p = gesture.location(in: self)
        if gesture.state == .began { pinchAnchor = hitTest(p, options: nil).first?.worldCoordinates ?? orbit.position }
        guard let anchor = pinchAnchor else { return }
        zoom = min(6, max(1, zoom * Double(gesture.scale))); gesture.scale = 1; frameView()
        if zoom <= 1 { orbit.position = focus; return }
        let point = unprojectPoint(SCNVector3(Float(p.x),Float(p.y),projectPoint(anchor).z))
        let old = orbit.position
        orbit.position = SCNVector3(old.x+anchor.x-point.x,old.y+anchor.y-point.y,old.z+anchor.z-point.z)
    }
    @objc private func activate(_ gesture: UITapGestureRecognizer) {
        guard let hit = hitTest(gesture.location(in: self), options: nil).first, let id = Int(hit.node.name ?? "") else { return }
        SCNTransaction.begin(); SCNTransaction.animationDuration = 0.22
        defer { SCNTransaction.commit(); updateDisplay() }
        switch id {
        case 1,11,41:
            power.toggle(); typed = ""
            for node in parts[11] ?? [] { node.position.z = power ? 0 : -0.025 }
            feedback?(power ? "电源开启" : "电源关闭")
        case 2,3,12,13,22,23,32,33:
            let i = id % 10 - 2
            ejected[i].toggle()
            for node in parts[12+i] ?? [] { node.position.z = ejected[i] ? 0.78 : 0 }
            for node in parts[22+i] ?? [] { node.eulerAngles.z = ejected[i] ? 1.26 : 0 }
            feedback?("软驱 \(i + 1)" + (ejected[i] ? " 已弹出" : " 已装盘"))
        case 100...:
            guard legends.indices.contains(id - 100) else { return }
            let key = legends[id - 100]
            for node in parts[id] ?? [] {
                node.runAction(.sequence([.moveBy(x: 0,y: -0.035,z: 0,duration: 0.06),.moveBy(x: 0,y: 0.035,z: 0,duration: 0.09)]))
            }
            guard power else { feedback?("请先打开主机电源"); return }
            if key == "BS" { if !typed.isEmpty { typed.removeLast() } }
            else if key == "RET" || key == "ESC" { typed = "" }
            else { typed = String((typed + (key == "SPACE" ? " " : key)).suffix(30)) }
            feedback?("键盘 · " + key)
        case 4,44: feedback?("彩色 CRT 与 RGB 接口")
        default: feedback?("拖动旋转，查看机身背面")
        }
    }
}
