#pragma once
#include "core_api.h"
#include <array>
#include <algorithm>

class HostInput {
    // At most one pending tap. Guest polling can be slower than Android touch events.
    struct Button {
        bool down=false;
        unsigned hold=0, pending=0;
        void request(bool value){
            if((down ^ bool(pending&1))==value)return;
            pending = pending==2 ? 1 : pending+1;
        }
        bool sample(unsigned press,unsigned release){
            if(hold)--hold;
            if(hold || !pending)return false;
            --pending; down=!down;
            hold=down ? press : release;
            return true;
        }
    };
    std::array<Button,512> keys{};
    std::array<Button,3> mouseButtons{};
    int x=0,y=0;
public:
    void key(int code,bool pressed){
        if(code>=0 && size_t(code)<keys.size())keys[code].request(pressed);
    }
    void mouse(int dx,int dy,unsigned buttons){
        x+=std::clamp(dx,-32767,32767);
        y+=std::clamp(dy,-32767,32767);
        for(size_t i=0;i<mouseButtons.size();i++) mouseButtons[i].request(buttons&(1u<<i));
    }
    void release(const NecCore& core){
        for(size_t i=0;i<keys.size();i++)if(keys[i].down)core.key(i,false);
        keys.fill({});mouseButtons.fill({});x=y=0;
        core.mouse(0,0,0);
    }
    void frame(const NecCore& core,bool shortDirections){
        for(size_t i=0;i<keys.size();i++){
            auto& button=keys[i];
            if(!button.hold && !button.pending)continue;
            bool arrow=i>=273 && i<=276;
            bool control=i==13 || i==32 || (i>=256 && i<=265) || arrow;
            bool tap=shortDirections && (i==258 || i==260 || i==262 || i==264 || arrow);
            if(button.sample(tap ? 1 : control ? 8 : 2, control && !tap ? 2 : 1))
                core.key(i,button.down);
        }
        unsigned buttons=0;
        for(size_t i=0;i<mouseButtons.size();i++){
            mouseButtons[i].sample(6,2);
            if(mouseButtons[i].down)buttons|=1u<<i;
        }
        core.mouse(x,y,buttons);
        x=y=0;
    }
};
