/* NEC Mobile: real and virtual-8086 DOS pathname operations only. */
#ifndef NEC_DOS_TRACE_H
#define NEC_DOS_TRACE_H
typedef void (*nec_dos_sink)(unsigned, const char*, int);
static nec_dos_sink dos_sink;
static struct {
    unsigned cs,ip,ss,sp,op;
    char name[128];
} dos_pending[8];
static unsigned dos_depth;

RETRO_API void necmobile_dos_sink(nec_dos_sink sink) {
    dos_sink=sink;
    dos_depth=0;
}
/* Observing a name must never set accessed/dirty bits or trigger MMIO.
 * Resolve only ordinary guest RAM. Ignore anything outside those ranges. */
static const UINT8* nec_ram_at(UINT32 addr, unsigned n) {
    addr &= CPU_ADRSMASK;
    if (addr<0xa0000 && n<=0xa0000-addr) return mem+addr;
    if (addr>=0x100000 && addr<0x110000 && n<=0x110000-addr) return mem+addr;
    if (addr>=0x110000 && addr<CPU_EXTLIMIT16 && n<=CPU_EXTLIMIT16-addr && CPU_EXTMEM)
        return CPU_EXTMEM+(addr-0x100000);
    return NULL;
}
static const UINT8* nec_dos_page(UINT32 addr) {
    if (CPU_STAT_PAGING) {
        const UINT8* p=nec_ram_at(CPU_STAT_PDE_BASE+((addr>>20)&0xffc),4);
        UINT32 entry;
        if (!p || !((entry=LOADINTELDWORD(p))&1) || (entry&0x80)) return NULL;
        p=nec_ram_at((entry&0xfffff000)+((addr>>10)&0xffc),4);
        if (!p || !((entry=LOADINTELDWORD(p))&1)) return NULL;
        addr=(entry&0xfffff000)+(addr&4095);
    }
    return nec_ram_at(addr,4096-(addr&4095));
}
void necmobile_dos_enter(unsigned op,unsigned ds,unsigned dx,unsigned cs,unsigned ip,unsigned ss,unsigned sp) {
    unsigned pos=ds*16u+dx, i,at;
    const UINT8* src=NULL;
    char name[128];
    if(!dos_sink || pos>=0xa0000 || !(op==0x3c || op==0x3d || op==0x41 ||
        op==0x4b || op==0x4e || op==0x43 || op==0x3b || op==0x56 || op==0x6c))return;
    for(i=0;i<127 && pos+i<0xa0000;i++){
        if(!i || !((pos+i)&4095))src=nec_dos_page(pos+i);
        if(!src)return;
        if(!*src)break;
        if(*src<32)return;
        name[i]=(char)*src++;
    }
    if(!i || i==127 || pos+i>=0xa0000)return;
    if(dos_depth==8)dos_depth=0;
    at=dos_depth++;
    dos_pending[at].cs=cs;dos_pending[at].ip=ip;
    dos_pending[at].ss=ss;dos_pending[at].sp=sp;dos_pending[at].op=op;
    memcpy(dos_pending[at].name,name,i);
    dos_pending[at].name[i]=0;
    dos_sink(op,dos_pending[at].name,-1);
}
void necmobile_dos_return(unsigned cs,unsigned ip,unsigned ss,unsigned sp,unsigned flags,unsigned ax) {
    unsigned i=dos_depth;
    while(i){
        --i;
        if(cs==dos_pending[i].cs && ip==dos_pending[i].ip && ss==dos_pending[i].ss && sp==dos_pending[i].sp) {
            dos_depth=i;
            dos_sink(dos_pending[i].op,dos_pending[i].name,(flags&1)?(int)ax:0);
            break;
        }
    }
}
#endif
