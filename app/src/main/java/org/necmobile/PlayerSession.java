package org.necmobile;

/** Main-thread decisions. The serial save worker only publishes the last completed revision. */
final class PlayerSession {
    private enum Phase { STARTING, RESTORING, ACTIVE, OPERATION, AUTO_SAVE, FAILED }
    private Phase phase=Phase.STARTING;
    boolean userPaused, resumed, focusGranted, appliedPause=true, everRunning, debugLive;
    int openDialogs;
    long revision;
    volatile long autoSavedRevision=-1;
    private boolean pendingSave;

    boolean starting(){return phase==Phase.STARTING;}
    boolean restoring(){return phase==Phase.RESTORING;}
    boolean failed(){return phase==Phase.FAILED;}
    boolean ready(){return phase==Phase.ACTIVE;}
    boolean busy(){return !ready();}
    void restoreAtStartup(){phase=Phase.RESTORING;}
    void started(boolean ok){phase=ok ? Phase.ACTIVE : Phase.FAILED;}
    void beginOperation(){phase=Phase.OPERATION;}
    void finishOperation(){phase=Phase.ACTIVE;}
    boolean shouldPause(){
        return !ready() || !resumed || !focusGranted || (!(debugLive && openDialogs==1) && (userPaused || openDialogs>0));
    }
    boolean applyPause(boolean pause){
        if(appliedPause==pause)return false;
        appliedPause=pause;
        if(!pause){revision++;everRunning=true;}
        return true;
    }
    boolean needsSave(long version){
        return everRunning && !failed() && autoSavedRevision!=version;
    }
    boolean beginAutoSave(){
        if(!needsSave(revision))return false;
        if(phase==Phase.OPERATION)pendingSave=true;
        if(!ready())return false;
        phase=Phase.AUTO_SAVE;
        return true;
    }
    boolean takePendingSave(){
        boolean pending=pendingSave;
        pendingSave=false;
        return pending;
    }
}
