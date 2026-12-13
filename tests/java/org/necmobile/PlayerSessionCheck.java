package org.necmobile;
public class PlayerSessionCheck {
    static void require(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        PlayerSession s=new PlayerSession();
        s.resumed=s.focusGranted=true;
        require(s.shouldPause() && !s.beginAutoSave());
        s.restoreAtStartup();require(s.shouldPause());
        s.started(true);require(!s.shouldPause() && s.applyPause(false) && s.revision==1);
        s.openDialogs++;s.focusGranted=false;require(s.applyPause(s.shouldPause()));
        s.openDialogs--;require(s.shouldPause());
        s.userPaused=true;s.focusGranted=true;require(s.shouldPause());
        s.userPaused=false;require(s.applyPause(s.shouldPause()) && s.revision==2);
        s.beginOperation();s.resumed=false;require(!s.beginAutoSave());
        s.finishOperation();require(s.takePendingSave() && !s.takePendingSave());
        require(s.beginAutoSave() && s.shouldPause() && !s.beginAutoSave());
        s.autoSavedRevision=s.revision;s.finishOperation();
        require(!s.beginAutoSave() && s.shouldPause());
        s.started(false);s.resumed=true;require(s.shouldPause() && !s.needsSave(99));
        System.out.println("PASS session lifecycle, focus, save serialization and revisions");
    }
}
