/* An implementation of the DOS CD-ROM request interface used by PC-98
 * emulator drivers which call FD80:262E with ES:BX pointing at the packet.
 * Only the emulated BIOS is extended. Normal ATAPI drivers continue to use
 * IDE. Both paths share the same TOC, sector source and CD-DA playback. */
#pragma once

extern int necmobile_cd_enabled(void);
extern void necmobile_cd_request(unsigned command, unsigned sub, unsigned error, unsigned header, unsigned bytes);

/* The IA-32 BIOS implements the paged linear block interface. Read packed
 * fields through it, including fields straddling a guest page boundary. */
static UINT8 nec_cd_READ8(UINT32 addr) {
    UINT8 n; MEML_READS(addr,&n,1); return n;
}
static UINT16 nec_cd_READ16(UINT32 addr) {
    UINT8 b[2]; MEML_READS(addr,b,2); return LOADINTELWORD(b);
}
static UINT32 nec_cd_READ32(UINT32 addr) {
    UINT8 b[4]; MEML_READS(addr,b,4); return LOADINTELDWORD(b);
}
static void nec_cd_WRITE8(UINT32 addr,UINT8 n) { MEML_WRITES(addr,&n,1); }
static void nec_cd_WRITE16(UINT32 addr,UINT16 n) {
    UINT8 b[2]; STOREINTELWORD(b,n); MEML_WRITES(addr,b,2);
}
static void nec_cd_WRITE32(UINT32 addr,UINT32 n) {
    UINT8 b[4]; STOREINTELDWORD(b,n); MEML_WRITES(addr,b,4);
}

static UINT32 nec_msf(UINT32 frames) {
    return ((frames / 4500) << 16) | (((frames / 75) % 60) << 8) | (frames % 75);
}
static UINT32 nec_lba(UINT32 value, UINT8 mode) {
    UINT32 frames;
    if (mode == 0) return value;
    if (mode!=1 || value>>24 || ((value>>8)&255)>=60 || (value&255)>=75) return 0xffffffff;
    frames = (value>>16)*4500 + ((value>>8)&255)*75 + (value&255);
    return frames < 150 ? 0 : frames-150;
}
static UINT8 nec_bcd(UINT32 n) { return (UINT8)(((n/10)<<4) | (n%10)); }
static void nec_q_msf(UINT8* dst, UINT32 frames) {
    dst[0]=(UINT8)(frames/4500);
    dst[1]=(UINT8)(frames/75%60);
    dst[2]=(UINT8)(frames%75);
}

static void nec_cd_stop(IDEDRV drive) {
    ideio.daplaying &= ~4;
    drive->daflag=0x13;
    drive->dalength=drive->dabufrem=0;
}

static int nec_cd_play(SXSIDEV cd, IDEDRV drive, UINT32 lba, UINT32 n) {
    if (lba>=(UINT32)cd->totals || !n) return 8;
    drive->dacurpos=lba;
    drive->dalength=MIN(n,(UINT32)cd->totals-lba);
    drive->dabufrem=0;
    drive->daflag=0x11;
    ideio.daplaying|=4;
    return 0;
}

static UINT nec_cd_ioctl(SXSIDEV cd, IDEDRV drive, UINT op, UINT32 buffer, UINT length, UINT fn) {
    UINT count, i;
    CDTRK tracks=sxsicd_gettrk(cd,&count);
    UINT32 pos=drive->dacurpos;
    if (!length) return 5;
    if (op==0x0c) {
        switch(fn) {
        case 1: return 0; /* disc is already locked */
        case 2: nec_cd_stop(drive); return 0;
        case 3: return 0; /* keep mixer routing */
        case 5: return 0;
        default: return 3;
        }
    }
    switch(fn) {
    case 0: /* device driver header (caller's CS:0000) */
        if (length<5) return 5;
        nec_cd_WRITE16(buffer+1,0);
        nec_cd_WRITE16(buffer+3,MEMR_READ16(CPU_SS,CPU_SP+2));
        break;
    case 1:
        if (length<6) return 5;
        nec_cd_WRITE32(buffer+2,nec_cd_READ8(buffer+1) ? nec_msf(pos+150) : pos);
        break;
    case 4:
        if (length<9) return 5;
        for(i=0;i<4;i++) {
            nec_cd_WRITE8(buffer+1+i*2,(UINT8)i);
            nec_cd_WRITE8(buffer+2+i*2,255);
        }
        break;
    case 6: /* closed, unlocked, raw + cooked, audio, prefetch, MSF */
        if (length<5) return 5;
        nec_cd_WRITE32(buffer+1,0x296);
        break;
    case 7:
        if (length<4) return 5;
        nec_cd_WRITE16(buffer+2,nec_cd_READ8(buffer+1) ? 2352 : 2048);
        break;
    case 8:
        if (length<5) return 5;
        nec_cd_WRITE32(buffer+1,(UINT32)cd->totals);
        break;
    case 9:
        if (length<2) return 5;
        nec_cd_WRITE8(buffer+1,1); /* same immutable disc */
        break;
    case 10:
        if (length<7) return 5;
        nec_cd_WRITE8(buffer+1,1);
        nec_cd_WRITE8(buffer+2,(UINT8)count);
        nec_cd_WRITE32(buffer+3,nec_msf((UINT32)cd->totals+150));
        break;
    case 11:
        if (length<7) return 5;
        i=nec_cd_READ8(buffer+1);
        if (!i || i>count) return 8;
        nec_cd_WRITE32(buffer+2,nec_msf(tracks[i-1].pos+150));
        nec_cd_WRITE8(buffer+6,tracks[i-1].adr_ctl==TRACKTYPE_DATA ? 0x40 : 0);
        break;
    case 12: {
        UINT8 q[10];
        if (length<11) return 5;
        /* No audio subchannel is available after playback ends. Returning
         * a stationary data LBA here makes DOS players wait forever. */
        if (drive->daflag!=0x11 && drive->daflag!=0x12) return 2;
        for(i=0;i+1<count && tracks[i+1].pos<=pos;++i) {}
        q[0]=(tracks[i].adr_ctl==TRACKTYPE_DATA ? 0x41 : 1);
        q[1]=nec_bcd(i+1); q[2]=1;
        nec_q_msf(q+3,pos-tracks[i].pos);
        q[6]=0;
        nec_q_msf(q+7,pos+150);
        MEML_WRITES(buffer+1,q,sizeof(q));
        break;
    }
    case 15:
        if (length<11) return 5;
        nec_cd_WRITE16(buffer+1,drive->daflag==0x12 ? 1 : 0);
        nec_cd_WRITE32(buffer+3,nec_msf(pos+150));
        nec_cd_WRITE32(buffer+7,nec_msf(pos+drive->dalength+150));
        break;
    default: return 3;
    }
    return 0;
}

static UINT nec_cd_dispatch(SXSIDEV cd, IDEDRV drive, UINT32 packet, UINT op, UINT* sub) {
    UINT length=nec_cd_READ8(packet);
    UINT32 lba, buffer;
    UINT n, i, size;
    UINT8 sector[2352];
    if (!cd || cd->devtype!=SXSIDEV_CDROM || !(cd->flag&SXSIFLAG_READY)) return 2;
    if (nec_cd_READ8(packet+1)) return 1;
    if (length<13) return 5;
    switch(op) {
    case 3: case 12: /* IOCTL input / output */
        if (length<20) return 5;
        buffer=((UINT32)nec_cd_READ16(packet+16)<<4)+nec_cd_READ16(packet+14);
        n=nec_cd_READ16(packet+18);
        if (buffer<0x400 || buffer>=0x110000) return 5;
        *sub=nec_cd_READ8(buffer);
        /* Direct driver callers may omit the transfer count. Only allow
         * known fixed-size read operations in that case. */
        if (!n && op==3) {
            static const UINT8 sizes[16]={5,6,0,0,9,0,5,4,5,2,7,7,11,0,0,11};
            if (*sub<16) n=sizes[*sub];
        }
        if (buffer+n>0x110000) return 5;
        return nec_cd_ioctl(cd,drive,op,buffer,n,*sub);
    case 13: case 14: /* open / close */
        return 0;
    case 0x80: case 0x82: case 0x83: /* read long / prefetch / seek */
        if (length<24 || (op==0x80 && length<25)) return 5;
        lba=nec_lba(nec_cd_READ32(packet+20),nec_cd_READ8(packet+13));
        if (lba>=(UINT32)cd->totals) return 8;
        if (op==0x82) return 0;
        nec_cd_stop(drive);
        drive->dacurpos=lba;
        if (op==0x83) return 0;
        n=nec_cd_READ16(packet+18);
        size=nec_cd_READ8(packet+24) ? 2352 : 2048;
        buffer=((UINT32)nec_cd_READ16(packet+16)<<4)+nec_cd_READ16(packet+14);
        if (buffer<0x400 || n>(UINT32)cd->totals-lba || buffer+n*size>0x110000) return 8;
        for(i=0;i<n;++i) {
            if (size==2352 ? sxsicd_readraw(cd,lba+i,sector)!=SUCCESS : sxsi_read(2,lba+i,sector,2048)!=0) {
                nec_cd_WRITE16(packet+18,(UINT16)i);
                return 11;
            }
            MEML_WRITES(buffer+i*size,sector,size);
        }
        drive->dacurpos=lba+n;
        return 0;
    case 0x84: /* play audio */
        if (length<22) return 5;
        lba=nec_lba(nec_cd_READ32(packet+14),nec_cd_READ8(packet+13));
        n=nec_cd_READ32(packet+18);
        return nec_cd_play(cd,drive,lba,n);
    case 0x85: /* first stop pauses, a second stop cancels */
        if (drive->daflag==0x11) {
            drive->daflag=0x12;
            ideio.daplaying&=~4;
        } else nec_cd_stop(drive);
        return 0;
    case 0x88:
        if (drive->daflag!=0x12) return 12;
        drive->daflag=0x11;
        ideio.daplaying|=4;
        return 0;
    default: return 3;
    }
}

static void nec_cd_bios(void) {
    UINT32 packet=((UINT32)CPU_ES<<4)+CPU_BX;
    IDEDRV drive=&ideio.dev[1].drv[0];
    UINT op=nec_cd_READ8(packet+2), sub=0;
    UINT error=nec_cd_dispatch(sxsi_getptr(2),drive,packet,op,&sub);
    UINT status=error ? 0x8100|error : 0x0100;
    if (drive->daflag==0x11) status|=0x0200;
    nec_cd_WRITE16(packet+3,(UINT16)status);
    necmobile_cd_request(op,sub,error,nec_cd_READ8(packet),op==3 || op==12 ? nec_cd_READ16(packet+18) : 0);
    CPU_REMCLOCK-=200;
}

#if defined(SUPPORT_SCSI)
#include "cd_scsi.h"
#endif
