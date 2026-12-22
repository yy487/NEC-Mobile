import XCTest
import UIKit

final class ImportUITests: XCTestCase {
    private func pickerCancel(_ app: XCUIApplication) -> XCUIElement {
        let button = app.buttons["Cancel"].firstMatch
        if button.exists { return button }
        return app.descendants(matching: .any).matching(NSPredicate(format: "label == 'Cancel'")).firstMatch
    }
    private func cancelPicker(_ app: XCUIApplication) {
        let cancel = pickerCancel(app)
        if cancel.isHittable { cancel.tap() }
        else { cancel.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.5)).tap() }
    }
    private func openPicker(_ app: XCUIApplication, _ action: String = "选择多张磁盘镜像") {
        let button = app.buttons["library.addGame"]
        XCTAssertTrue(button.waitForExistence(timeout: 10)); button.tap()
        let choice = app.buttons[action]
        XCTAssertTrue(choice.waitForExistence(timeout: 5)); choice.tap()
        XCTAssertTrue(pickerCancel(app).waitForExistence(timeout: 30))
    }
    private func item(_ app:XCUIApplication,_ name:String)->XCUIElement {
        app.descendants(matching:.any).matching(NSPredicate(format:"label == %@ OR label BEGINSWITH %@ OR label BEGINSWITH %@",name,name+".",name+",")).firstMatch
    }
    private func findFixture(_ app:XCUIApplication,_ name:String)->XCUIElement {
        let expected=item(app,name)
        if expected.waitForExistence(timeout:8) {return expected}
        let fixtures=item(app,"ImportUI")
        if fixtures.exists {fixtures.tap()}
        if expected.waitForExistence(timeout:3){return expected}
        // directoryURL is a suggestion; Files may start in Recents or a previous provider.
        let browse=app.buttons["Browse"].firstMatch
        if browse.exists && browse.isHittable {browse.tap()}
        let local=item(app,UIDevice.current.userInterfaceIdiom == .pad ? "On My iPad" : "On My iPhone")
        for _ in 0..<5 {
            if local.exists && local.isHittable {break}
            let back=app.navigationBars.buttons.element(boundBy:0)
            guard back.exists && back.isHittable && back.label != "Cancel" else {break}
            back.tap()
        }
        if local.exists && local.isHittable {local.tap()}
        let documents=item(app,"NEC Mobile")
        if documents.waitForExistence(timeout:3) && documents.isHittable {documents.tap()}
        if fixtures.waitForExistence(timeout:4) && fixtures.isHittable {fixtures.tap()}
        if !expected.waitForExistence(timeout:8) {
            print("Picker hierarchy before selection: "+app.debugDescription)
        }
        return expected
    }
    private func choose(_ app: XCUIApplication, _ name: String, folder: Bool = false) {
        let file = findFixture(app,name)
        XCTAssertTrue(file.waitForExistence(timeout: 15), app.debugDescription)
        file.tap()
        if folder {
            let current = app.navigationBars.descendants(matching: .any).matching(NSPredicate(format: "label == %@ OR label BEGINSWITH %@", name, name + ",")).firstMatch
            if !current.waitForExistence(timeout: 2) { file.doubleTap() }
            XCTAssertTrue(current.waitForExistence(timeout: 5), app.debugDescription)
        }
        let open = app.buttons["Open"].firstMatch
        if open.waitForExistence(timeout: 2) && open.isEnabled { open.tap() }
        else { let add = app.buttons["Add"].firstMatch; if add.exists && add.isEnabled { add.tap() } }
    }
    private func addSelected(_ app: XCUIApplication, _ title: String) {
        let confirm = app.buttons["library.confirmImport"]
        XCTAssertTrue(confirm.waitForExistence(timeout: 15), app.debugDescription)
        XCTAssertEqual(app.staticTexts["library.suggestedName"].label, title)
        XCTAssertTrue(confirm.isEnabled); confirm.tap()
        XCTAssertTrue(app.staticTexts[title].firstMatch.waitForExistence(timeout: 20), app.debugDescription)
    }
    private func record(_ app: XCUIApplication, _ name: String) {
        let shot = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); shot.name = name; shot.lifetime = .keepAlways; add(shot)
    }
    private func ready(_ app: XCUIApplication) {
        let wheel = app.buttons["展开工具栏"]
        XCTAssertTrue(wheel.waitForExistence(timeout: 30), app.debugDescription)
        let error=app.alerts["操作未完成"]
        let finished=XCTNSPredicateExpectation(predicate:NSPredicate{_,_ in error.exists || (wheel.exists && wheel.isEnabled)},object:nil)
        XCTAssertEqual(XCTWaiter.wait(for:[finished],timeout:30),.completed)
        if error.exists {let detail=error.staticTexts.allElementsBoundByIndex.map(\.label).joined(separator:" / ");print("Startup alert: "+detail);XCTFail(detail)}
    }
    private func states(_ app: XCUIApplication) {
        ready(app); app.buttons["展开工具栏"].tap(); app.buttons["菜单"].tap()
        let button = app.buttons["即时存档 / 读档"]
        XCTAssertTrue(button.waitForExistence(timeout: 5)); button.tap()
        XCTAssertTrue(app.buttons["state.slot.1"].waitForExistence(timeout: 5))
    }
    private func launch(_ platform:String) -> XCUIApplication {
        continueAfterFailure = false
        let app = XCUIApplication(bundleIdentifier: "org.necmobile.ios")
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US", "--import-ui-fixtures"]
        app.launch()
        if app.alerts["第一次使用 NEC Mobile？"].waitForExistence(timeout:3) {app.buttons["开始引导"].tap();app.buttons["下一步"].tap();app.buttons["关闭"].tap()}
        if !app.buttons["library.addGame"].waitForExistence(timeout: 3) {
            let library = app.buttons["游戏库"].firstMatch
            if library.exists && library.isHittable { library.tap() }
        }
        XCTAssertTrue(app.buttons["library.addGame"].waitForExistence(timeout: 10), app.debugDescription)
        XCTAssertTrue(app.buttons[platform].waitForExistence(timeout:10));app.buttons[platform].tap()
        return app
    }
    func testIPadFDI() {
        let app = launch("PC-98")
        XCUIDevice.shared.orientation = .landscapeLeft
        defer { XCUIDevice.shared.orientation = .portrait }
        openPicker(app)
        for name in ["テスト1","テスト2"] {
            let file = findFixture(app, name)
            XCTAssertTrue(file.waitForExistence(timeout: 10),app.debugDescription)
            file.tap()
        }
        record(app,"ipad-fdi-selected")
        let open = app.buttons["Open"].firstMatch
        if open.exists && open.isEnabled { open.tap() } else { app.buttons["Add"].firstMatch.tap() }
        XCTAssertTrue(app.staticTexts["已选择 2 个文件"].waitForExistence(timeout: 20),app.debugDescription)
        record(app,"ipad-fdi-returned")
        addSelected(app,"テスト")
        app.staticTexts["テスト"].firstMatch.tap()
        app.buttons["磁盘"].tap()
        XCTAssertTrue(app.staticTexts["テスト1.fdi"].firstMatch.waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts["テスト2.fdi"].firstMatch.exists)
        record(app,"ipad-fdi-library")
    }
    func testMultiDiskAndInvalidInput() {
        let app=launch("PC-88")
        openPicker(app)
        for name in ["UI-Disks","UI-Second"] {
            let row=findFixture(app,name)
            XCTAssertTrue(row.waitForExistence(timeout:10));row.tap()
        }
        let open=app.buttons["Open"].firstMatch
        if open.exists && open.isEnabled {open.tap()} else {app.buttons["Add"].firstMatch.tap()}
        XCTAssertTrue(app.staticTexts["已选择 2 个文件"].waitForExistence(timeout:15))
        // Copy mode returns a temporary parent, never use that directory as the game title.
        let title = app.staticTexts["library.suggestedName"].label
        XCTAssertTrue(["UI-Disks", "UI-Second"].contains(title))
        addSelected(app,title)
        app.staticTexts[title].firstMatch.tap()
        app.buttons["磁盘"].tap()
        if !app.staticTexts["UI-Disks.d88"].firstMatch.isHittable {app.swipeUp()}
        XCTAssertTrue(app.staticTexts["UI-Disks.d88"].firstMatch.exists)
        if !app.staticTexts["UI-Second.d88"].firstMatch.isHittable {app.swipeUp()}
        XCTAssertTrue(app.staticTexts["UI-Second.d88"].firstMatch.exists)
        app.navigationBars.buttons.element(boundBy:0).tap()
        openPicker(app); choose(app, "UI-Bad")
        XCTAssertTrue(app.buttons["library.confirmImport"].waitForExistence(timeout: 15)); app.buttons["library.confirmImport"].tap()
        XCTAssertTrue(app.alerts["操作未完成"].waitForExistence(timeout: 15)); record(app, "import-error"); app.buttons["知道了"].tap()
        openPicker(app);record(app,"document-picker");cancelPicker(app)
    }
    func testManualNameAndSession() {
        let app=launch("PC-88")
        openPicker(app,"选择单张磁盘镜像");choose(app,"UI-Disks")
        let manual=app.buttons["library.useManualName"];XCTAssertTrue(manual.waitForExistence(timeout:15));manual.tap()
        let field=app.textFields["library.importName"]
        XCTAssertTrue(field.waitForExistence(timeout:8),app.debugDescription)
        field.tap();field.typeText(" Custom");let title=field.value as? String ?? ""
        XCTAssertTrue(title.contains("Custom"));record(app,"manual-name")
        app.buttons["library.confirmImport"].tap()
        let game=app.staticTexts[title].firstMatch;XCTAssertTrue(game.waitForExistence(timeout:20));game.tap()
        app.buttons["资料"].tap()
        let remove = app.buttons["移除游戏"]
        if !remove.isHittable { app.swipeUp() }; if !remove.isHittable { app.swipeUp() }
        remove.tap(); XCTAssertTrue(app.alerts["移除游戏？"].waitForExistence(timeout: 5)); app.alerts.buttons["取消"].tap()
        app.buttons["修复磁盘名称编码"].tap()
        XCTAssertTrue(app.buttons["关闭"].waitForExistence(timeout: 5)); app.buttons["关闭"].tap()
        app.navigationBars.buttons.element(boundBy: 0).tap()
        app.buttons["启动 "+title].tap()
        states(app); app.buttons["state.slot.1"].tap(); app.buttons["保存当前进度"].tap()
        states(app); app.buttons["state.slot.1"].tap(); app.buttons["编辑存档备注"].tap()
        let note=app.textFields.firstMatch
        XCTAssertTrue(note.waitForExistence(timeout:5));note.tap();note.typeText("Chapter 2");app.buttons["保存备注"].tap()
        let savedLabel = XCTNSPredicateExpectation(predicate:NSPredicate(format:"label CONTAINS %@", "Chapter 2"),object:app.buttons["state.slot.1"])
        XCTAssertEqual(XCTWaiter.wait(for:[savedLabel],timeout:10),.completed)
        app.buttons["返回游戏"].tap();ready(app)
        XCUIDevice.shared.press(.home); sleep(2);app.activate();ready(app)
        states(app); app.buttons["state.slot.1"].tap(); app.buttons["保存当前进度"].tap()
        XCTAssertTrue(app.alerts["覆盖存档？"].waitForExistence(timeout: 5)); record(app, "overwrite-confirmation"); app.alerts.buttons["取消"].tap()
        app.buttons["返回游戏"].tap(); ready(app)
        app.buttons["展开工具栏"].tap(); app.buttons["菜单"].tap(); exitMenu(app)
        let exit = app.buttons["保存并退出"]
        XCTAssertTrue(exit.waitForExistence(timeout: 5)); exit.tap()
        XCTAssertTrue(app.buttons["library.addGame"].waitForExistence(timeout: 20))
    }
    private func exitMenu(_ app: XCUIApplication) {
        let button = app.buttons["退出游戏"]
        XCTAssertTrue(app.buttons["即时存档 / 读档"].waitForExistence(timeout: 8))
        if !button.isHittable { app.swipeUp() }
        button.tap()
    }
    func testSingleNFDAndStorage() {
        let app=launch("PC-98")
        openPicker(app,"选择单张磁盘镜像"); choose(app,"UI-NFD");addSelected(app,"UI-NFD")
        app.buttons["启动 UI-NFD"].tap();ready(app)
        XCTAssertFalse(app.alerts["操作未完成"].exists);record(app,"pc98-nfd-opened")
        app.buttons["展开工具栏"].tap();app.buttons["快存"].tap();ready(app)
        app.buttons["展开工具栏"].tap();app.buttons["菜单"].tap();exitMenu(app);app.buttons["保存并退出"].tap()
        XCTAssertTrue(app.buttons["library.addGame"].waitForExistence(timeout:30))
        app.tabBars.buttons["管理"].tap()
        app.buttons["存储清理"].tap()
        let disks=app.buttons.matching(NSPredicate(format:"label BEGINSWITH %@", "游戏磁盘")).firstMatch
        XCTAssertTrue(disks.waitForExistence(timeout:10));disks.tap();record(app,"storage-disks")
        app.navigationBars.buttons.element(boundBy:0).tap()
        let compress=app.buttons["深度压缩已有存档"];if !compress.isHittable {app.swipeUp()};XCTAssertTrue(compress.waitForExistence(timeout:10));compress.tap();app.swipeDown()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format:"label BEGINSWITH %@", "压缩完成")).firstMatch.waitForExistence(timeout:30))
        let clean=app.buttons["清理列出的残留"]
        if !clean.isHittable { app.swipeUp() };clean.tap();app.alerts.buttons["清理"].tap();app.swipeDown()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format:"label BEGINSWITH %@", "已释放")).firstMatch.waitForExistence(timeout:10))
        XCTAssertFalse(clean.exists);record(app,"storage-cleaned")
        app.tabBars.buttons["设置"].tap()
        let updates = app.buttons["最近更新"]
        if !updates.isHittable { app.swipeUp() }; updates.tap()
        XCTAssertTrue(app.switches["联网时自动检查"].waitForExistence(timeout:10))
    }
    func testFolderZIPAndDOSImport() {
        let app=launch("PC-88")
        openPicker(app,"游戏文件夹");choose(app,"UIFolder",folder:true);addSelected(app,"UIFolder");record(app,"folder-imported")
        openPicker(app,"游戏 ZIP");choose(app,"UI-Archive");addSelected(app,"UI-Archive")
        app.buttons["PC-98"].tap()
        openPicker(app,"DOS 游戏目录");choose(app,"UIDOS",folder:true)
        let commit=app.buttons["dos.commit"];XCTAssertTrue(commit.waitForExistence(timeout:20))
        XCTAssertEqual(XCTWaiter.wait(for:[XCTNSPredicateExpectation(predicate:NSPredicate(format:"enabled == true"),object:commit)],timeout:20),.completed)
        record(app,"dos-wizard");commit.tap();XCTAssertTrue(app.staticTexts["UIDOS"].firstMatch.waitForExistence(timeout:30));record(app,"dos-imported")
    }
}
