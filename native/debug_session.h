#pragma once
#include "core_api.h"
#include <cstdio>
#include <deque>
#include <sstream>
#include <string>
#include <vector>

// Owned by the emulation thread. No file logging, key capture or raw host
// paths. DOS strings remain CP932 until the platform's display boundary.
class DebugSession {
    struct Entry { uint64_t at; std::string text; unsigned repeats=1; };
    using Trail = std::deque<Entry>;
    Trail events, dos;
    uint64_t frames=0;
    unsigned dosFailures=0;
    void append(Trail& list, std::string line) {
        if (!list.empty() && list.back().text==line) {
            list.back().at=frames;
            ++list.back().repeats;
            return;
        }
        if (list.size()>=96) list.pop_front();
        list.push_back({frames,std::move(line)});
    }
    static void history(std::ostringstream& out, const Trail& list) {
        for (auto it=list.rbegin();it!=list.rend();++it) {
            out << '#' << it->at << "  " << it->text;
            if (it->repeats>1) out << "  x" << it->repeats;
            out << '\n';
        }
    }
    static void dump(std::ostringstream& out, const NecCore* core, uint32_t address, int bank) {
        size_t count = core->memory ? core->memory(nullptr,0) : 0;
        if (!count || count>1024) return;
        std::vector<NecMemoryRegion> regions(count);
        if (core->memory(regions.data(),count)!=count) return;
        const NecMemoryRegion* selected=nullptr;
        char line[128];
        for (const auto& r:regions) {
            if (!r.data || !r.size) continue;
            if (!selected && (bank<0 || unsigned(bank)==r.id) && address>=r.address &&
                address-r.address<r.size) selected=&r;
            std::snprintf(line,sizeof(line),"%X  %s  %08X-%08X\n",r.id,r.name,r.address,
                          unsigned(r.address+r.size-1));
            out << line;
        }
        if (!selected) { out << "\nAddress outside RAM"; return; }
        const auto& r=*selected;
        out << "\n" << r.name << '\n';
        size_t offset=address-r.address;
        for (size_t i=0;i<128 && offset+i<r.size;i+=8) {
            std::snprintf(line,sizeof(line),"%08X  ",address+unsigned(i));
            out << line;
            std::string ascii;
            for (size_t j=0;j<8 && offset+i+j<r.size;++j) {
                unsigned b=r.data[offset+i+j];
                std::snprintf(line,sizeof(line),"%02X ",b);
                out << line;
                ascii+=char(b>=32 && b<127 ? b : '.');
            }
            out << " " << ascii << '\n';
        }
    }
public:
    void clear() { events.clear(); dos.clear(); dosFailures=0; }
    void begin() { clear(); frames=0; event("Start"); }
    void frame() { ++frames; }
    void event(const char* text) {
        if (!text || !*text) return;
        std::string line(text);
        if (line.size()>200 || line.find_first_of("/\\\r\n\f")!=std::string::npos) return;
        for (unsigned char c:line) if (c<32 || c>126) return;
        append(events,std::move(line));
    }
    void file(unsigned op,const char* name,int result) {
        if (!name || !*name) return;
        const char* kind=op==0x3b?"CHDIR":op==0x3c?"CREATE":op==0x41?"DELETE":op==0x4b?"EXEC":
                         op==0x4e?"FIND":op==0x43?"ATTR":op==0x56?"RENAME":"OPEN";
        std::string base=std::string(kind)+" "+name;
        if (result>=0 && !dos.empty() && dos.back().text==base) dos.pop_back();
        if (result>0) ++dosFailures;
        if (result>=0) base+=result==0 ? " [OK]" : " [DOS "+std::to_string(result)+"]";
        append(dos,std::move(base));
    }
    // Four local views: machine, RAM, host events, guest DOS calls.
    std::string capture(const NecCore* core, uint32_t address, int bank) const {
        std::ostringstream out;
        out.precision(5);
        out << core->name << "  ABI " << core->version << "\nFrame " << frames
            << "  " << core->fps() << " Hz  Mouse reads " << (core->mouseReads ? core->mouseReads() : 0) << '\n';
        if (core->debug) out << core->debug();
        out << "\f";
        dump(out,core,address,bank);
        out << "\f";
        history(out,events);
        out << "\f";
        if (core->platform==98) {
            out << "INT 21h   DOS errors " << dosFailures << '\n';
            history(out,dos);
        }
        return out.str();
    }
};
