#pragma once
// Only extend a fresh copy of the bundled, single-partition FreeDOS(98) template.
// Never expand an existing user disk or shift partition 0.
namespace {
void appendAuxiliary(const std::string& target) {
    std::fstream image(target,std::ios::binary|std::ios::in|std::ios::out|std::ios::ate);
    constexpr unsigned header=4096, ss=512, spt=17, heads=8, cylinders=460, extra=18;
    constexpr unsigned tracks=spt*heads, count=tracks*extra, payload=cylinders*tracks*ss;
    require(image && image.tellg()==header+payload,"Unexpected FreeDOS template length");
    std::array<uint8_t,header+2*ss> prefix{};
    image.seekg(0); image.read(reinterpret_cast<char*>(prefix.data()),prefix.size());
    auto* p=prefix.data();
    auto* table=p+header+ss;
    require(image && dword(p+8)==header && dword(p+12)==payload && dword(p+16)==ss &&
            dword(p+20)==spt && dword(p+24)==heads && dword(p+28)==cylinders &&
            table[0]==0xa1 && table[1]==0xa1 && word(table+14)==cylinders-1 &&
            std::all_of(table+32,table+ss,[](uint8_t byte){return !byte;}),
            "Auxiliary drive requires the single-partition FreeDOS template");
    auto put=[](uint8_t* bytes,unsigned n,int length=2) {
        for(int i=0;i<length;++i) bytes[i]=uint8_t(n>>(8*i));
    };
    put(p+12,payload+count*ss,4);
    put(p+28,cylinders+extra,4);
    uint8_t* entry=table+32;
    entry[0]=0x20; entry[1]=0x81;
    put(entry+6,cylinders); put(entry+10,cylinders);
    entry[12]=spt-1; entry[13]=heads-1; put(entry+14,cylinders+extra-1);
    memcpy(entry+16,"DOS auxiliary   ",16);
    std::vector<uint8_t> data(count*ss);
    auto* b=data.data();
    memcpy(b,"\xeb\xfe\x90" "NECMOB  ",11);
    put(b+11,ss); b[13]=1; put(b+14,1); b[16]=2; put(b+17,192);
    put(b+19,count); b[21]=0xf8; put(b+22,8); put(b+24,spt); put(b+26,heads);
    put(b+28,payload/ss,4); b[36]=0x80; b[38]=0x29; put(b+39,0x04030201,4);
    memcpy(b+43,"NO NAME    FAT12   ",19); b[510]=0x55; b[511]=0xaa;
    for (unsigned offset : {ss,9*ss}) { b[offset]=0xf8; b[offset+1]=b[offset+2]=0xff; }
    image.seekp(header+payload);
    image.write(reinterpret_cast<char*>(b),data.size());
    image.seekp(0); image.write(reinterpret_cast<char*>(p),prefix.size()); image.close();
    require(bool(image),"Cannot create auxiliary partition");
    Volume test(target,false,false,1);
    require(test.filesystem.fs_type==FS_FAT12 && test.disk.bytes==data.size(),"Invalid auxiliary drive");
    DWORD free=0; FATFS* fs=nullptr;
    fatResult(f_getfree("0:",&free,&fs),"Check auxiliary FAT");
    require(free==fs->n_fatent-2,"Auxiliary drive is not empty");
}
}
