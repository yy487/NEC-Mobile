/* NEC Mobile: real-mode DOS pathname operations only. No file contents or host paths. */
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
void necmobile_dos_enter(unsigned op,unsigned ds,unsigned dx,unsigned cs,unsigned ip,unsigned ss,unsigned sp) {
    unsigned pos=ds*16u+dx, i,at;
    if(!dos_sink || pos>=0xa0000 || !(op==0x3c || op==0x3d || op==0x41 ||
        op==0x4b || op==0x4e || op==0x43 || op==0x3b || op==0x56 || op==0x6c))return;
    for(i=0;i<127 && pos+i<0xa0000 && mem[pos+i];i++)if(mem[pos+i]<32)return;
    if(!i || i==127 || pos+i>=0xa0000)return;
    if(dos_depth==8)dos_depth=0;
    at=dos_depth++;
    dos_pending[at].cs=cs;dos_pending[at].ip=ip;
    dos_pending[at].ss=ss;dos_pending[at].sp=sp;dos_pending[at].op=op;
    memcpy(dos_pending[at].name,mem+pos,i);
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
