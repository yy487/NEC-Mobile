/* Included by the NP2kai libretro frontend. Keep its normal IDE/ATAPI,
 * CD-DA mixer, disk reset and snapshot paths. The adapter services reads. */
#include "cd_bridge.h"
#include <diskimage/cddfile.h>

static const NecCdV1* nec_disc;
static char nec_cue[MAX_PATH];
static _CDINFO nec_toc;
static unsigned nec_packets, nec_last_packet;
static unsigned nec_scsi, nec_scsi_last, nec_scsi_errors;
void necmobile_scsi_request(unsigned command,unsigned status) {
    ++nec_scsi;
    nec_scsi_last=command;
    if (status) ++nec_scsi_errors;
}
static unsigned nec_requests, nec_last_request, nec_request_errors, nec_request_failure;
int necmobile_cd_enabled(void) { return nec_disc!=NULL; }
static unsigned nec_codes[8], nec_error_header, nec_error_bytes;
void necmobile_cd_request(unsigned command,unsigned sub,unsigned error,unsigned header,unsigned bytes) {
    ++nec_requests;
    nec_last_request=(command<<8)|sub;
    if (nec_last_request!=nec_codes[0]) {
        memmove(nec_codes+1,nec_codes,sizeof(nec_codes)-sizeof(nec_codes[0]));
        nec_codes[0]=nec_last_request;
    }
    if (error && !(nec_last_request==0x030c && error==2)) { /* no active audio */
        ++nec_request_errors;
        nec_request_failure=(nec_last_request<<8)|error;
        nec_error_header=header;
        nec_error_bytes=bytes;
    }
}
static unsigned nec_panics, nec_soft_resets, nec_last_fault, nec_fault_code, nec_fault_cs, nec_fault_ip;
static char nec_panic[512];

/* A failed transition into protected mode may immediately reboot the guest.
 * Keep the original fault visible after the BIOS has already started again. */
void necmobile_fault(unsigned vector, unsigned code, unsigned cs, unsigned ip) {
    nec_last_fault=vector;
    nec_fault_code=code;
    nec_fault_cs=cs;
    nec_fault_ip=ip;
}
void necmobile_cpu_reset(const char* reason) {
    if (!reason) { ++nec_soft_resets; return; }
    ++nec_panics;
    snprintf(nec_panic,sizeof(nec_panic),"\n%.*s\nPC %04X:%08X  CR0 %08X  CR2 %08X\n"
             "Last fault %02X [%04X] at %04X:%08X\n"
             "GDT %08X:%04X  IDT %08X:%04X\n"
             "SS:ESP %04X:%08X  EFLAGS %08X\n%.120s",
             (int)MIN(96,strcspn(reason,"\r\n")),reason,(unsigned)CPU_CS,(unsigned)CPU_PREV_EIP,
             (unsigned)CPU_CR0,(unsigned)CPU_CR2,nec_last_fault,nec_fault_code,nec_fault_cs,nec_fault_ip,
             (unsigned)CPU_GDTR_BASE,(unsigned)CPU_GDTR_LIMIT,(unsigned)CPU_IDTR_BASE,(unsigned)CPU_IDTR_LIMIT,
             (unsigned)CPU_SS,(unsigned)CPU_ESP,(unsigned)REAL_EFLAGREG,cpu_disasm2str(CPU_PREV_EIP));
}

RETRO_API bool necmobile_cd_v1(const char* path, const NecCdV1* disc) {
    nec_cue[0] = 0;
    nec_disc = NULL;
    nec_packets = nec_last_packet = 0;
    nec_scsi = nec_scsi_last = nec_scsi_errors = 0;
    nec_requests = nec_last_request = nec_request_errors = nec_request_failure = 0;
    nec_error_header=nec_error_bytes=0;
    memset(nec_codes,0,sizeof(nec_codes));
    nec_panics = nec_soft_resets = nec_last_fault = nec_fault_code = nec_fault_cs = nec_fault_ip = 0;
    nec_panic[0] = 0;
    if (!path || !*path) return !disc;
    if (!disc || disc->size != sizeof(*disc) || !disc->read || !disc->tracks ||
        disc->tracks > 99 || strlen(path) >= sizeof(nec_cue)) return false;
    strcpy(nec_cue, path);
    nec_disc = disc;
    return true;
}

void necmobile_prepare_ide(void) {
    if (nec_disc) {
        np2cfg.dipsw[1] |= 0x20;  /* IDE enabled, secondary master */
        np2cfg.idetype[2] = SXSIDEV_CDROM;
    }
    snprintf(np2cfg.idecd[2], MAX_PATH, "%s", nec_cue);
}

void necmobile_atapi_packet(unsigned cmd) {
    ++nec_packets;
    nec_last_packet = cmd;
}

static BRESULT nec_cd_reopen(SXSIDEV dev) {
    return (nec_disc && dev->hdl == (INTPTR)&nec_toc) ? SUCCESS : FAILURE;
}
static void nec_cd_close(SXSIDEV dev) { (void)dev; }
static void nec_cd_destroy(SXSIDEV dev) { dev->hdl = 0; }
static REG8 nec_cd_read(SXSIDEV dev, FILEPOS lba, UINT8* buf, UINT bytes) {
    if (sxsi_prepare(dev) != SUCCESS || !nec_disc) return 0x60;
    while (bytes) {
        UINT n = MIN(bytes, 2048);
        if (lba < 0 || lba >= dev->totals) return 0x40;
        if (!nec_disc->read(nec_disc->image, (uint32_t)lba, buf, n, 0)) return 0xd0;
        CPU_REMCLOCK -= n;
        buf += n;
        bytes -= n;
        ++lba;
    }
    return 0;
}

int necmobile_raw_sector(SXSIDEV dev, FILEPOS lba, void* buf) {
    if (dev->hdl != (INTPTR)&nec_toc) return -1;
    if (!nec_disc || lba < 0 || lba >= dev->totals || sxsi_prepare(dev) != SUCCESS) return FAILURE;
    return nec_disc->read(nec_disc->image, (uint32_t)lba, buf, 2352, 1) ? SUCCESS : FAILURE;
}

BRESULT necmobile_open_cue(SXSIDEV dev, const OEMCHAR* path) {
    unsigned i;
    if (!nec_disc || dev->drv != 2 || strcmp(path,nec_cue)) return FAILURE;
    memset(&nec_toc, 0, sizeof(nec_toc));
    nec_toc.trks = nec_disc->tracks;
    dev->mediatype = 0;
    for (i=0; i<nec_toc.trks; ++i) {
        const NecCdTrack* src = &nec_disc->toc[i];
        CDTRK t = &nec_toc.trk[i];
        t->adr_ctl = src->audio ? TRACKTYPE_AUDIO : TRACKTYPE_DATA;
        t->point = (UINT8)(i+1);
        t->pos = t->start_sector = src->index;
        t->pos0 = t->str_sec = t->pregap_sector = src->start;
        t->pregap_sectors = src->index - src->start;
        t->end_sec = t->end_sector = src->end - 1;
        t->sectors = src->end - src->start;
        t->track_sectors = src->end - src->index;
        t->sector_size = (UINT16)src->sectorSize;
        dev->mediatype |= src->audio ? SXSIMEDIA_AUDIO : SXSIMEDIA_DATA;
    }
    dev->totals = nec_disc->toc[i-1].end;
    nec_toc.trk[i].adr_ctl = TRACKTYPE_AUDIO;
    nec_toc.trk[i].point = 0xaa;
    nec_toc.trk[i].pos = (UINT32)dev->totals;
    dev->hdl = (INTPTR)&nec_toc;
    dev->reopen = nec_cd_reopen;
    dev->read = nec_cd_read;
    dev->close = nec_cd_close;
    dev->destroy = nec_cd_destroy;
    dev->size = 2048;
    dev->sectors = 8;
    dev->surfaces = 17;
    dev->cylinders = (UINT16)((dev->totals+135)/136);
    dev->headersize = 0;
    return SUCCESS;
}

RETRO_API const char* necmobile_cd_path(void) {
    SXSIDEV dev = sxsi_getptr(2);
    if (!dev || dev->devtype != SXSIDEV_CDROM || !(dev->flag & SXSIFLAG_READY) ||
        dev->hdl != (INTPTR)&nec_toc) return "";
    return dev->fname;
}

RETRO_API const char* necmobile_registers_v1(void) {
    static char text[1024];
    snprintf(text,sizeof(text),
        "IA-32  %s  CS:EIP %04X:%08X\n"
        "FLAGS %08X\n"
        "EAX %08X  EBX %08X\nECX %08X  EDX %08X\n"
        "ESI %08X  EDI %08X\nEBP %08X  ESP %08X\n"
        "DS %04X  ES %04X  SS %04X  FS %04X  GS %04X\n"
        "FDC %u  CMD %02X  C/H/R/N %u/%u/%u/%u  ST %02X\n"
        "CPU resets %u  panics %u%s\n"
        "ATAPI packets %u  last %02X\n"
        "SCSI BIOS %u  last %02X  ERR %u\n"
        "MSCDEX %u  last %04X  ERR %u",
        CPU_STAT_VM86 ? "VM86" : CPU_STAT_PM ? "Protected" : "Real",
        (unsigned)CPU_CS,(unsigned)CPU_EIP,(unsigned)REAL_EFLAGREG,
        (unsigned)CPU_EAX,(unsigned)CPU_EBX,(unsigned)CPU_ECX,(unsigned)CPU_EDX,
        (unsigned)CPU_ESI,(unsigned)CPU_EDI,(unsigned)CPU_EBP,(unsigned)CPU_ESP,
        (unsigned)CPU_DS,(unsigned)CPU_ES,(unsigned)CPU_SS,(unsigned)CPU_FS,(unsigned)CPU_GS,
        fdc.us,fdc.cmd,fdc.C,fdc.H,fdc.R,fdc.N,fdc.status,
        nec_soft_resets,nec_panics,nec_panic,nec_packets,nec_last_packet,
        nec_scsi,nec_scsi_last,nec_scsi_errors,
        nec_requests,nec_last_request,nec_request_errors);
    if (nec_requests) {
        size_t used=strlen(text);
        snprintf(text+used,sizeof(text)-used,"\nCD  %04X %04X %04X %04X %04X %04X %04X %04X",
                 nec_codes[0],nec_codes[1],nec_codes[2],nec_codes[3],nec_codes[4],nec_codes[5],nec_codes[6],nec_codes[7]);
    }
    if (nec_request_errors) {
        size_t used=strlen(text);
        snprintf(text+used,sizeof(text)-used,"\nLast driver error %06X  header %u  bytes %u",
                 nec_request_failure,nec_error_header,nec_error_bytes);
    }
    return text;
}
