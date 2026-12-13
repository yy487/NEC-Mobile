#include "../../native/host_input.h"
#include <cassert>
static int held, buttons, dx;
int main(){
    NecCore core{};
    core.key=[](int code,bool down){held=down ? code : 0;};
    core.mouse=[](int x,int,unsigned mask){buttons=mask;dx=x;};
    HostInput input;
    input.key(273,true);input.key(273,false);
    input.mouse(3,0,1);input.mouse(4,0,0);
    input.frame(core,true);assert(held==273 && buttons==1 && dx==7);
    input.frame(core,true);assert(!held && buttons==1 && !dx);
    for(int i=0;i<5;i++)input.frame(core,true);
    assert(!buttons);
    input.key(13,true); input.key(13,false);
    for(int i=0;i<8;i++){input.frame(core,false);assert(held==13);}
    input.frame(core,false);assert(!held);
    input.key(32,true);input.mouse(9,1,2);input.frame(core,true);
    input.release(core);assert(!held && !buttons && !dx);
}
