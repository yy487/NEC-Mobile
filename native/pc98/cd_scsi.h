/* PC-9801-55 BIOS CD-ROM, shared with the IDE secondary master. Only
 * service BIOS requests for an otherwise empty target. No extra mounted
 * image, file handle, TOC, audio clock or persistent SCSI device is needed. */
#pragma once

extern void necmobile_scsi_request(unsigned op,unsigned status);

static UINT32 nec_be32(const UINT8* p) {
    return ((UINT32)p[0]<<24)|((UINT32)p[1]<<16)|((UINT32)p[2]<<8)|p[3];
}
static void nec_store_be32(UINT8* p,UINT32 n) {
    p[0]=(UINT8)(n>>24); p[1]=(UINT8)(n>>16); p[2]=(UINT8)(n>>8); p[3]=(UINT8)n;
}
static UINT32 nec_scsi_frame(const UINT8* p) {
    return nec_lba(((UINT32)p[0]<<16)|((UINT32)p[1]<<8)|p[2],1);
}
static unsigned nec_scsi_cd_command(SXSIDEV cd,IDEDRV drive,const UINT8* cdb,UINT8* data,UINT capacity) {
    CDTRK tracks;
    UINT count,i,n;
    UINT32 lba,end;
    int msf=(cdb[1]&2)!=0;
    if (!cd || cd->devtype!=SXSIDEV_CDROM || !(cd->flag&SXSIFLAG_READY) || capacity<1024) return 2;
    tracks=sxsicd_gettrk(cd,&count);
    switch (cdb[0]) {
    case 0: case 0x1e: /* test unit ready, prevent/allow removal */
        return 0;
    case 3: /* request sense */
        data[0]=0x70; data[7]=10; return 0;
    case 0x12: /* inquiry, direct-access HDD is type 0, CD-ROM is 5 */
        data[0]=5; data[1]=0x80; data[2]=2; data[3]=2; data[4]=31;
        memcpy(data+8,"NEC     CD-ROM          1.00",28);
        return 0;
    case 0x15: /* mode select: only the read-only 2048-byte block mode */
        return 0;
    case 0x1a: /* mode sense */
        data[0]=11; data[2]=0x80; data[3]=8; data[10]=8; return 0;
    case 0x1b: /* start/stop; guest may not eject a fixed boot disc */
        if (!(cdb[4]&1)) nec_cd_stop(drive);
        return 0;
    case 0x25: /* read capacity */
        nec_store_be32(data,(UINT32)cd->totals-1);
        nec_store_be32(data+4,2048); return 0;
    case 0x08: case 0x28: case 0xa8: /* READ(6/10/12) */
    case 0x0b: case 0x2b: /* SEEK(6/10) */
        if (cdb[0]<0x20) {
            lba=nec_be32(cdb)&0x1fffff;
            n=cdb[4]?cdb[4]:256;
        } else {
            lba=nec_be32(cdb+2);
            n=cdb[0]==0xa8 ? nec_be32(cdb+6) : ((UINT)cdb[7]<<8)|cdb[8];
        }
        if (lba>=(UINT32)cd->totals) return 2;
        nec_cd_stop(drive);
        drive->dacurpos=lba;
        if (cdb[0]==0x0b || cdb[0]==0x2b) return 0;
        if (n>capacity/2048 || n>(UINT32)cd->totals-lba) return 2;
        for (i=0;i<n;++i) if (sxsi_read(2,lba+i,data+i*2048,2048)) return 2;
        drive->dacurpos=lba+n;
        return 0;
    case 0x43: /* READ TOC: include the AA lead-out descriptor */
        i=cdb[6]==0xaa ? count : cdb[6] ? cdb[6]-1 : 0;
        if (i>count) return 2;
        n=2+8*(count+1-i);
        data[0]=(UINT8)(n>>8); data[1]=(UINT8)n;
        data[2]=1; data[3]=(UINT8)count;
        for(data+=4;i<=count;++i,data+=8) {
            data[1]=tracks[i].adr_ctl;
            data[2]=tracks[i].point;
            nec_store_be32(data+4,msf ? nec_msf(tracks[i].pos+150) : tracks[i].pos);
        }
        return 0;
    case 0x42: /* READ SUB-CHANNEL, current position */
        /* After end-of-play, report a cleared Q position. An old, fixed
         * timestamp is indistinguishable from stalled playback to CD-SD. */
        lba=(drive->daflag==0x11 || drive->daflag==0x12) ? drive->dacurpos : 0;
        data[1]=(UINT8)drive->daflag;
        if (!(cdb[2]&0x40)) return 0;
        if (cdb[3]!=1) return 2;
        for(i=0;i+1<count && tracks[i+1].pos<=lba;++i) {}
        data[3]=12;
        data[4]=1;
        data[5]=tracks[i].adr_ctl;
        data[6]=tracks[i].point;
        data[7]=1;
        nec_store_be32(data+8,msf ? nec_msf(lba+150) : lba);
        nec_store_be32(data+12,msf ? nec_msf(lba-tracks[i].pos) : lba-tracks[i].pos);
        return 0;
    case 0x45:
        return nec_cd_play(cd,drive,nec_be32(cdb+2),((UINT)cdb[7]<<8)|cdb[8]) ? 2 : 0;
    case 0x47: /* PLAY AUDIO MSF */
        lba=nec_scsi_frame(cdb+3);
        end=nec_scsi_frame(cdb+6);
        return end<=lba || end==0xffffffff || nec_cd_play(cd,drive,lba,end-lba) ? 2 : 0;
    case 0x4b:
        if (cdb[8]&1) {
            if (drive->daflag==0x12) { drive->daflag=0x11; ideio.daplaying|=4; }
        } else if (drive->daflag==0x11) {
            drive->daflag=0x12;
            ideio.daplaying&=~4;
        }
        return 0;
    case 0x4e: nec_cd_stop(drive); return 0;
    default: return 2; /* CHECK CONDITION, including all writes */
    }
}

unsigned necmobile_scsi_cd(const UINT8* cdb,UINT8* data,UINT capacity) {
    unsigned status;
    memset(data,0,capacity);
    status=nec_scsi_cd_command(sxsi_getptr(2),&ideio.dev[1].drv[0],cdb,data,capacity);
    necmobile_scsi_request(cdb[0],status);
    return status;
}
