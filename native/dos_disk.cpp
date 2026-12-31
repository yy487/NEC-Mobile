#ifndef _WIN32
#include <jni.h>
#endif
#include <cstdio>
#include <cstring>
#include <cstdint>
#include <algorithm>
#include <array>
#include <fstream>
#include "media.h"
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
#include <functional>
#include <map>
#include <set>
#include <cstdlib>
#include <sys/stat.h>
#include <fcntl.h>
#ifdef _WIN32
#include "dos_stream.h"
#else
#include <unistd.h>
#endif
extern "C" {
#include "ff.h"
#include "diskio.h"
}

namespace {
uint16_t word(const uint8_t* p) { return p[0] | uint16_t(p[1]) << 8; }
uint32_t dword(const uint8_t* p) { return word(p) | uint32_t(word(p + 2)) << 16; }
void require(bool condition, const char* message) { if (!condition) throw std::runtime_error(message); }
void fatResult(FRESULT result, const char* operation) {
    if (result != FR_OK) throw std::runtime_error(std::string(operation) + " (FAT " + std::to_string(result) + ")");
}
#ifndef _WIN32
std::string jtext(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* text = env->GetStringUTFChars(value, nullptr);
    std::string result = text ? text : "";
    if (text) env->ReleaseStringUTFChars(value, text);
    return result;
}
std::string jbytes(JNIEnv* env, jbyteArray value) {
    if (!value) return {};
    std::string result(env->GetArrayLength(value), '\0');
    env->GetByteArrayRegion(value, 0, jsize(result.size()), reinterpret_cast<jbyte*>(result.data()));
    return result;
}
using VolumeFile = FILE;
VolumeFile* openVolume(const std::string& path,bool write) {
    return write ? fopen(path.c_str(), "r+b") : mediaStream(path.c_str());
}
#endif
struct HdiDisk {
    VolumeFile* file = nullptr;
    uint64_t volume = 0, bytes = 0;
    unsigned sectorSize = 512;
    std::array<uint8_t,2> signature{};
    std::vector<uint64_t> sectorOffsets;
    std::string format = "hdi";
    bool floppy = false;
    bool readOnly = true;
    bool inferred = false;
    bool elf = false;
    void detectLayout() {
        if(!readOnly || !floppy || bytes!=1261568 || sectorSize!=1024)return;
        std::array<uint8_t,5120> check{};
        if(!transfer(0,5,check.data(),false))return;
        if(!memcmp(check.data()+4,"ELFDOS FORMAT",13)){
            std::array<uint8_t,1024> directory{};
            elf=transfer(640,1,directory.data(),false) &&
                !memcmp(directory.data(),"IPL.SYS\0",8) && !memcmp(directory.data()+24,"ELFDOS.SYS\0",11);
            if(elf)throw std::runtime_error("ELF-DOS IPL and resource directory at 0xA0000");
        }
        unsigned declared=word(check.data()+11);
        // In a custom IPL, the two bytes at 0x0b may just be instructions.
        // Protect a plausible declared BPB even if the filesystem is damaged.
        if ((declared==128 || declared==256 || declared==512 || declared==1024 || declared==2048 || declared==4096) &&
            (check[16]==1 || check[16]==2 || word(check.data()+19)==1232)) return;
        inferred=!memcmp(check.data()+1024,"\xfe\xff\xff",3) &&
            !memcmp(check.data()+1024,check.data()+3072,2048);
    }
    unsigned partitions = 0, selected = 0;
    std::vector<unsigned> dosPartitions;
    std::string partitionTypes;
    bool transfer(uint64_t sector, unsigned count, uint8_t* data, bool write) {
        if (sectorOffsets.empty()) {
            if (fseeko(file, int64_t(volume + sector * sectorSize), SEEK_SET)) return false;
            return (write ? fwrite(data, sectorSize, count, file) : fread(data, sectorSize, count, file)) == count;
        }
        for (unsigned i = 0; i < count; ++i) {
            uint64_t offset = sectorOffsets.at(size_t(sector + i));
            if (fseeko(file, int64_t(offset), SEEK_SET)) return false;
            size_t size = write ? fwrite(data + size_t(i) * sectorSize, 1, sectorSize, file) : fread(data + size_t(i) * sectorSize, 1, sectorSize, file);
            if (size != sectorSize) return false;
        }
        return true;
    }
    // Only classify N88 disks. Use the original CHR offsets for the directory
    // track, without converting mixed-sector data or handing it to FatFs.
    bool n88Directory(unsigned cylinders, unsigned heads, unsigned perTrack, unsigned firstSize) {
        if(heads!=2 || !readOnly)return false;
        unsigned track, blockCount, clusterCount, sectorBytes;
        if(firstSize==128 && perTrack==26 && (cylinders==77 || cylinders==78)){
            track=70;blockCount=26;clusterCount=cylinders*2;sectorBytes=256;
        }else if(firstSize==256 && perTrack==16 && cylinders==40){
            track=37;blockCount=8;clusterCount=160;sectorBytes=256;
        }else if(firstSize==512 && perTrack==8 && cylinders==80){
            track=80;blockCount=16;clusterCount=160;sectorBytes=512;
        }else return false;
        std::vector<uint8_t> data(perTrack*sectorBytes);
        for(unsigned i=0;i<perTrack;i++){
            if(fseeko(file,int64_t(sectorOffsets.at(track*perTrack+i)),SEEK_SET) ||
               fread(data.data()+i*sectorBytes,1,sectorBytes,file)!=sectorBytes)return false;
        }
        const uint8_t* fat=data.data()+data.size()-768;
        if(fat[0]!=0xfe || fat[track*perTrack*sectorBytes/(blockCount*256)]!=0xfe ||
           memcmp(fat,fat+256,256) || memcmp(fat,fat+512,256))return false;
        std::set<unsigned> used;
        for(size_t at=0;at<data.size()-1024;at+=16){
            if(data[at]==0xff)break;
            if(!data[at])continue;
            unsigned cluster=data[at+10];
            for(;;){
                if(!cluster || cluster>=clusterCount || !used.insert(cluster).second)return false;
                unsigned next=fat[cluster];
                if(next>0xc0 && next<=0xc0+blockCount)break;
                cluster=next;
            }
        }
        return !used.empty();
    }
    // NFD R0 stores 163 x 26 sector descriptors. Only expose an unambiguous
    // FAT layout to the read-only scanner. NP2kai still mounts the original.
    bool openNfd(uint64_t length) {
        constexpr unsigned tracks=163, slots=26, header=288+tracks*slots*16+16;
        if (!readOnly || length<header) return false;
        std::array<uint8_t,15> id{};
        if (fseeko(file,0,SEEK_SET) || fread(id.data(),1,id.size(),file)!=id.size() ||
            memcmp(id.data(),"T98FDDIMAGE.R0",id.size())) return false;
        std::vector<uint8_t> table(header);
        require(!fseeko(file,0,SEEK_SET) && fread(table.data(),1,header,file)==header,"NFD header is truncated");
        uint64_t offset=dword(table.data()+272);
        const unsigned heads=table[277];
        require(offset>=header && offset<=length && (heads==1 || heads==2),"Invalid NFD geometry");
        unsigned size=0, perTrack=0;
        for (unsigned t=0;t<tracks;t++) {
            std::array<uint64_t,slots> row{};
            unsigned used=0;
            for(unsigned j=0;j<slots;j++) {
                const uint8_t* s=table.data()+288+(t*slots+j)*16;
                if(s[0]==0xff) continue;
                require(s[0]==t/heads && s[1]==t%heads && s[2] && s[2]<=slots &&
                        s[3]>=2 && s[3]<=5 && !s[5] && !s[6],"NFD has irregular sectors");
                if(!size) size=128u<<s[3];
                require(size==(128u<<s[3]) && !row[s[2]-1] && offset+size<=length,"Invalid NFD sector data");
                row[s[2]-1]=offset;
                offset+=size;
                ++used;
            }
            if(!used) continue;
            if(!perTrack) perTrack=used;
            require(used==perTrack && sectorOffsets.size()==t*perTrack &&
                    std::find(row.begin(),row.begin()+used,0)==row.begin()+used,"NFD has missing sectors");
            sectorOffsets.insert(sectorOffsets.end(),row.begin(),row.begin()+used);
        }
        require(size && offset==length && sectorOffsets.size()%(heads*perTrack)==0,"Invalid NFD capacity");
        sectorSize=size; bytes=uint64_t(size)*sectorOffsets.size(); floppy=true; format="nfd";
        return true;
    }
    bool openD88(uint64_t length) {
        if (length < 0x2b0) return false;
        std::array<uint8_t,0x2b0> header{};
        fseeko(file, 0, SEEK_SET);
        if (fread(header.data(), 1, header.size(), file) != header.size()) return false;
        uint32_t firstSize=dword(header.data()+0x1c);
        if(dword(header.data()+0x20)==0x2a0 && firstSize>=0x2a0 && firstSize<=length && header[0x1b]<=0x20)
            throw std::runtime_error(firstSize<length ? "D88 contains multiple legacy disks" : "D88 uses 160 track slots");
        if (firstSize != length || dword(header.data() + 0x20) < header.size() || header[0x1b] > 0x20) return false;
        struct Sector { unsigned cylinder, head, number; uint64_t offset; };
        std::vector<Sector> sectors;
        unsigned cylinders = 0, heads = 0, perTrack = 0, physical = 0;
        for (unsigned track = 0; track < 164; ++track) {
            uint64_t at = dword(header.data() + 0x20 + track * 4);
            if (!at) continue;
            require(at >= header.size() && at + 16 <= length, "D88 track is truncated");
            std::array<uint8_t,16> record{};
            fseeko(file, int64_t(at), SEEK_SET);
            require(fread(record.data(), 1, record.size(), file) == record.size(), "D88 sector header is truncated");
            unsigned count = word(record.data() + 4);
            require(count > 0 && count <= 36, "D88 track layout is unsupported");
            if (!perTrack) perTrack = count;
            require(perTrack == count, "D88 has irregular tracks");
            for (unsigned index = 0; index < count; ++index) {
                require(at + 16 <= length, "D88 sector header is truncated");
                fseeko(file, int64_t(at), SEEK_SET);
                require(fread(record.data(), 1, record.size(), file) == record.size(), "D88 sector header is truncated");
                unsigned size = word(record.data() + 14);
                require(record[0] * 2u + record[1] == track && record[1] < 2 && record[2] > 0 && record[2] <= perTrack,
                        "D88 sector IDs are irregular");
                require(record[3] <= 5 && size == (128u << record[3]) && !record[7] && !record[8],
                        "D88 protected or irregular sectors require manual startup");
                require(word(record.data() + 4) == count && at + 16 + size <= length, "D88 sector data is truncated");
                if (!physical) physical = size;
                bool n88 = physical==128 && perTrack==26 && size==(track ? 256u : 128u);
                require(n88 || (physical!=128 && physical==size), "D88 has mixed sector sizes");
                sectors.push_back({record[0], record[1], record[2], at + 16});
                cylinders = std::max(cylinders, unsigned(record[0]) + 1);
                heads = std::max(heads, unsigned(record[1]) + 1);
                at += 16 + size;
            }
        }
        require(cylinders && heads && perTrack && physical, "D88 has no readable sectors");
        sectorOffsets.assign(size_t(cylinders) * heads * perTrack, 0);
        for (const Sector& sector : sectors) {
            size_t index = (size_t(sector.cylinder) * heads + sector.head) * perTrack + sector.number - 1;
            require(!sectorOffsets[index], "D88 has duplicate sector IDs");
            sectorOffsets[index] = sector.offset;
        }
        require(std::find(sectorOffsets.begin(), sectorOffsets.end(), 0) == sectorOffsets.end(), "D88 has missing sectors");
        if(n88Directory(cylinders,heads,perTrack,physical))throw std::runtime_error("N88 FAT8 directory and three matching tables");
        require(physical>=512,"D88 small or mixed physical sectors");
        sectorSize = physical; bytes = sectorOffsets.size() * uint64_t(physical); floppy = true; format = "d88";
        return true;
    }
    explicit HdiDisk(const std::string& path, bool write, bool allowFloppy = false, int requested = -1) {
        readOnly=!write;
        file = openVolume(path,write);
        require(file != nullptr, "Cannot open DOS disk image");
        try {
            fseeko(file, 0, SEEK_END);
            uint64_t length = uint64_t(ftello(file));
            if (allowFloppy && (openNfd(length) || openD88(length))) {
                std::vector<uint8_t> boot(sectorSize);
                require(transfer(0, 1, boot.data(), false), "Cannot read floppy boot sector");
                signature = {boot[510], boot[511]};
                detectLayout();
                return;
            }
            std::array<uint8_t,32> header{};
            fseeko(file, 0, SEEK_SET);
            require(fread(header.data(), 1, header.size(), file) == header.size(), "HDI header is truncated");
            uint64_t headerSize = dword(header.data() + 8), payload = dword(header.data() + 12);
            unsigned physical = dword(header.data() + 16), sectors = dword(header.data() + 20), heads = dword(header.data() + 24), cylinders = dword(header.data() + 28);
            if(allowFloppy && readOnly && length==1261568 && headerSize!=4096){
                // Raw 2HD: require matching BPB geometry, not just a .fdi extension.
                volume=0;bytes=length;sectorSize=1024;floppy=true;format="raw-2hd";
                detectLayout();
                require(inferred || (word(header.data()+11)==1024 && word(header.data()+19)==1232 &&
                        word(header.data()+24)==8 && word(header.data()+26)==2 &&
                        word(header.data()+14)>0 && header[16] && word(header.data()+22)),
                        "Raw 2HD without a recognized DOS BPB");
                return;
            }
            // Some early PC-98 HDIs use 256-byte physical sectors and 1024-byte FAT sectors.
            // Only the partition table uses the physical geometry. FatFs must see the BPB size.
            require(headerSize >= 32 && (physical == 256 || physical == 512 || physical == 1024 || physical == 2048) && sectors && heads && cylinders, "Unsupported HDI geometry");
            require(sectors <= 256 && heads <= 256 && cylinders <= 65536 &&
                    uint64_t(physical) * sectors * heads * cylinders == payload, "HDI geometry and capacity differ");
            fseeko(file, 0, SEEK_END);
            require(uint64_t(ftello(file)) >= headerSize + payload, "HDI data is truncated");
            if (allowFloppy && heads <= 2 && cylinders <= 164 && sectors <= 36 && payload <= 4 * 1024 * 1024) {
                require(physical>=512,"FDI uses 256-byte physical sectors");
                volume = headerSize; bytes = payload; sectorSize = physical; floppy = true; format = "fdi";
                std::array<uint8_t,512> boot{};
                fseeko(file, int64_t(volume), SEEK_SET);
                require(fread(boot.data(), 1, boot.size(), file) == boot.size(), "Floppy boot sector is truncated");
                signature = {boot[510], boot[511]};
                detectLayout();
                return;
            }
            std::array<uint8_t,512> table{};
            fseeko(file, int64_t(headerSize + physical), SEEK_SET);
            require(fread(table.data(), 1, table.size(), file) == table.size(), "PC-98 partition table is truncated");
            // Legacy 256-byte IPL1 tables have eight entries, followed by a full
            // erased sector. Never ignore a partially populated second sector.
            std::array<char,4> ipl{};
            bool shortTable=physical==256 && std::all_of(table.begin()+256,table.end(),[](uint8_t x){return x==0xe5;}) &&
                !fseeko(file,int64_t(headerSize+4),SEEK_SET) && fread(ipl.data(),1,4,file)==4 && !memcmp(ipl.data(),"IPL1",4);
            std::vector<std::pair<uint64_t,uint64_t>> spans;
            int best = -1;
            for (unsigned index = 0; index < (shortTable ? 8u : 16u); index++) {
                const uint8_t* entry = table.data() + index * 32;
                if (!entry[0] && !entry[1]) continue;
                ++partitions;
                char code[16];
                snprintf(code,sizeof(code),"%u:%02X%02X",index,entry[0],entry[1]);
                if (!partitionTypes.empty()) partitionTypes += ", ";
                partitionTypes += code;
                unsigned mid = entry[0] & 0x7f, sid = entry[1] & 0x7f;
                unsigned startSector = entry[8], startHead = entry[9], startCylinder = word(entry + 10);
                require(startSector < sectors && startHead < heads && startCylinder < cylinders,
                        "Invalid PC-98 partition start");
                uint64_t start = ((uint64_t(startCylinder) * heads + startHead) * sectors + startSector) * physical;
                unsigned lastSector = entry[12], lastHead = entry[13], lastCylinder = word(entry+14);
                require(lastSector < sectors && lastHead < heads && lastCylinder < cylinders,
                        "Invalid PC-98 partition end");
                // Some PC-98 formatters record only the inclusive final cylinder.
                uint64_t end = (!lastSector && !lastHead ? uint64_t(lastCylinder+1)*heads*sectors :
                    (uint64_t(lastCylinder)*heads+lastHead)*sectors+lastSector+1)*physical;
                require(start >= physical + 512 && start < end && end <= payload, "Invalid PC-98 partition range");
                for (auto span : spans)
                    require(end <= span.first || start >= span.second, "Overlapping PC-98 partitions");
                spans.emplace_back(start,end);
                if (!((mid == 0x21 && (sid == 1 || sid == 0x21)) || (mid == 0x20 && (sid == 1 || sid == 0x11)))) continue;
                std::array<uint8_t,512> boot{};
                require(!fseeko(file, int64_t(headerSize + start), SEEK_SET) &&
                        fread(boot.data(), 1, boot.size(), file) == boot.size(), "Cannot read DOS partition");
                unsigned logical = word(boot.data() + 11);
                uint64_t count = word(boot.data() + 19);
                if (!count) count = dword(boot.data() + 32);
                require((logical == 512 || logical == 1024 || logical == 2048 || logical == 4096) &&
                        count && boot[13] && word(boot.data()+22) && count*logical <= end-start,
                        "Invalid FAT geometry or volume crosses partition end");
                dosPartitions.push_back(index);
                int priority = (entry[0]&0x80) ? 2 : (entry[1]&0x80) ? 1 : 0;
                if (requested >= 0 ? int(index) != requested : priority <= best) continue;
                selected = index; best = priority;
                volume = headerSize + start; bytes = count*logical; sectorSize = logical;
                signature = {boot[510], boot[511]};
            }
            require(volume != 0, "No supported PC-98 DOS FAT12/FAT16 partition");
        } catch (...) { fclose(file); file = nullptr; throw; }
    }
    ~HdiDisk() { if (file) fclose(file); }
};
HdiDisk* currentDisk = nullptr;
std::mutex fatMutex;
struct Volume {
    HdiDisk disk;
    FATFS filesystem{};
    Volume(const std::string& path, bool write, bool allowFloppy = false, int requested = -1) : disk(path, write, allowFloppy, requested) {
        currentDisk = &disk;
        FRESULT result = f_mount(&filesystem, "0:", 1);
        if (result != FR_OK || (filesystem.fs_type != FS_FAT12 && filesystem.fs_type != FS_FAT16)) {
            f_mount(nullptr, "0:", 0); currentDisk = nullptr;
            throw std::runtime_error("Template must contain a readable FAT12 or FAT16 DOS volume");
        }
    }
    ~Volume() { f_mount(nullptr, "0:", 0); currentDisk = nullptr; }
};
std::string readFile(const char* name) {
    FIL file{};
    if (f_open(&file, name, FA_READ) != FR_OK) return {};
    if (f_size(&file) > 65536) { f_close(&file); throw std::runtime_error("DOS startup script is too large"); }
    std::string data(size_t(f_size(&file)), '\0'); UINT count = 0;
    FRESULT result = f_read(&file, data.data(), UINT(data.size()), &count);
    f_close(&file); fatResult(result, "Read startup script");
    require(count == data.size(), "Truncated startup script");
    return data;
}
void writeFile(const char* name, const std::string& bytes, bool replace) {
    FIL file{};
    fatResult(f_open(&file, name, FA_WRITE | (replace ? FA_CREATE_ALWAYS : FA_CREATE_NEW)), "Create DOS file");
    UINT written = 0;
    FRESULT result = f_write(&file, bytes.data(), UINT(bytes.size()), &written);
    FRESULT close = f_close(&file);
    fatResult(result, "Write DOS file"); fatResult(close, "Close DOS file");
    require(written == bytes.size(), "DOS disk is full");
}
#ifndef _WIN32
void throwJava(JNIEnv* env, const std::exception& error) {
    env->ThrowNew(env->FindClass("java/io/IOException"), error.what());
}
#endif
void requireDosSystem() {
    FILINFO kernel{};
    bool freedos = f_stat("0:/KERNEL.SYS", &kernel) == FR_OK && !(kernel.fattrib & AM_DIR) && kernel.fsize > 0;
    for (const char* path : freedos ? std::vector<const char*>{"0:/KERNEL.SYS", "0:/COMMAND.COM"} :
                                    std::vector<const char*>{"0:/IO.SYS", "0:/MSDOS.SYS", "0:/COMMAND.COM"}) {
        FILINFO info{};
        require(f_stat(path, &info) == FR_OK && !(info.fattrib & AM_DIR) && info.fsize > 0,
                "DOS template is missing its system files or COMMAND.COM");
    }
}
bool exists(const char* name) {
    FILINFO info{};
    return f_stat(name, &info) == FR_OK && !(info.fattrib & AM_DIR) && info.fsize > 0;
}
std::string jsonText(const std::string& value) {
    std::string result = "\"";
    for (unsigned char byte : value) {
        if (byte == '"' || byte == '\\') { result += '\\'; result += char(byte); }
        else if (byte < 32 || byte >= 127) {
            char escaped[7]; snprintf(escaped, sizeof(escaped), "\\u%04x", unsigned(byte)); result += escaped;
        } else result += char(byte);
    }
    return result + "\"";
}
#ifndef _WIN32
void copyDisk(const std::string& sourcePath, const std::string& target, bool& created) {
    int output = ::open(target.c_str(), O_CREAT | O_EXCL | O_WRONLY, 0600);
    require(output >= 0, "Output disk already exists or cannot be created");
    created = true;
    auto source=mediaOpen(sourcePath.c_str(),O_RDONLY);
    try {
        require(source!=nullptr,"Cannot read DOS template");
        packMedia([&](void* data,int n){ return int(mediaRead(source,data,n)); },output,mediaLimit,0,false);
    } catch(...) {
        if(source) mediaClose(source);
        close(output);
        throw;
    }
    mediaClose(source);
    require(close(output)==0,"Copying DOS template failed");
}
#endif
}

extern "C" DSTATUS disk_initialize(BYTE drive) { return drive == 0 && currentDisk ? 0 : STA_NOINIT; }
extern "C" DSTATUS disk_status(BYTE drive) { return disk_initialize(drive); }
extern "C" DRESULT disk_read(BYTE drive, BYTE* buffer, LBA_t sector, UINT count) {
    if (drive || !currentDisk || !count || uint64_t(sector) + count > currentDisk->bytes / currentDisk->sectorSize) return RES_PARERR;
    auto& disk = *currentDisk;
    if (!disk.transfer(sector, count, buffer, false)) return RES_ERROR;
    // PC-98 DOS has its own boot code. This signature is only exposed to FatFs.
    if (sector == 0) {
        // Only a read-only directory probe. Never use an inferred FAT view for
        // extraction, rewriting, mounting or as evidence that DOS is missing.
        if(disk.inferred){
            const uint8_t synthetic[]={0xeb,0x1c,0x90,'N','E','C',' ',' ',' ',' ',' ',0,4,1,1,0,2,192,0,208,4,254,2,0,8,0,2,0};
            memcpy(buffer,synthetic,sizeof(synthetic));
            memset(buffer+28,0,8);
        }
        // VALDOS02 uses two leading 0x60 bytes before the jump. FatFs checks
        // offset 0, so normalize only the read-only view of this exact variant.
        if(disk.readOnly && disk.floppy && !memcmp(buffer,"\x60\x60\xeb" "VALDOS02",11) &&
                word(buffer+11)==disk.sectorSize && buffer[13]==1 && word(buffer+14)==1 &&
                buffer[16]==2 && word(buffer+17)==192 && word(buffer+19)==1232 &&
                disk.bytes==1232ull*disk.sectorSize && word(buffer+22)==2)
            buffer[0]=0xeb;
        buffer[510] = 0x55; buffer[511] = 0xaa;
    }
    return RES_OK;
}
extern "C" DRESULT disk_write(BYTE drive, const BYTE* buffer, LBA_t sector, UINT count) {
    if (drive || !currentDisk || !count || uint64_t(sector) + count > currentDisk->bytes / currentDisk->sectorSize) return RES_PARERR;
    if (currentDisk->readOnly) return RES_WRPRT;
    auto& disk = *currentDisk;
    if (sector == 0) {
        std::vector<uint8_t> data(buffer, buffer + size_t(count) * disk.sectorSize);
        data[510] = disk.signature[0]; data[511] = disk.signature[1];
        return disk.transfer(sector, count, data.data(), true) ? RES_OK : RES_ERROR;
    }
    return disk.transfer(sector, count, const_cast<uint8_t*>(buffer), true) ? RES_OK : RES_ERROR;
}
extern "C" DRESULT disk_ioctl(BYTE drive, BYTE command, void* buffer) {
    if (drive || !currentDisk) return RES_NOTRDY;
    switch (command) {
    case CTRL_SYNC: return currentDisk->readOnly || (fflush(currentDisk->file)==0 && fsync(fileno(currentDisk->file))==0) ? RES_OK : RES_ERROR;
    case GET_SECTOR_COUNT: *static_cast<LBA_t*>(buffer) = LBA_t(currentDisk->bytes / currentDisk->sectorSize); return RES_OK;
    case GET_SECTOR_SIZE: *static_cast<WORD*>(buffer) = WORD(currentDisk->sectorSize); return RES_OK;
    case GET_BLOCK_SIZE: *static_cast<DWORD*>(buffer) = 1; return RES_OK;
    default: return RES_PARERR;
    }
}

#ifndef _WIN32
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_hdiInfo(JNIEnv* env, jclass, jstring path) {
    std::lock_guard<std::mutex> lock(fatMutex);
    try {
        Volume volume(jtext(env, path), false); requireDosSystem(); DWORD free = 0; FATFS* filesystem = nullptr;
        fatResult(f_getfree("0:", &free, &filesystem), "Read free space");
        uint64_t available = uint64_t(free) * filesystem->csize * volume.disk.sectorSize;
        std::string info = std::string(filesystem->fs_type == FS_FAT16 ? "FAT16" : "FAT12") + " · " +
            std::to_string(volume.disk.sectorSize) + " B/sector · " + std::to_string(available / 1048576) + " MB free";
        return env->NewStringUTF(info.c_str());
    } catch (const std::exception& error) { throwJava(env, error); return nullptr; }
}
extern "C" JNIEXPORT jbyteArray JNICALL Java_org_necmobile_Native_dosAutoexec(JNIEnv* env, jclass, jstring path) {
    std::lock_guard<std::mutex> lock(fatMutex);
    try {
        Volume volume(jtext(env, path), false); std::string data = readFile("0:/AUTOEXEC.BAT");
        jbyteArray result = env->NewByteArray(jsize(data.size()));
        env->SetByteArrayRegion(result, 0, jsize(data.size()), reinterpret_cast<const jbyte*>(data.data()));
        return result;
    } catch (const std::exception& error) { throwJava(env, error); return nullptr; }
}
#endif
namespace {
std::set<std::string> probeDriveB(const std::string& path, unsigned& budget) {
    std::set<std::string> markers;
    if (!budget) return markers;
    FIL file{};
    fatResult(f_open(&file, ("0:/"+path).c_str(), FA_READ), "Read program");
    std::string data(std::min<unsigned>({budget, unsigned(f_size(&file)), 2u*1024*1024}), '\0');
    UINT count = 0;
    auto result = f_read(&file,data.data(),UINT(data.size()),&count);
    f_close(&file); fatResult(result,"Scan program");
    budget -= count;
    // Corroborate a series of drive-relative volume markers with actual local files.
    for (size_t i=0; i+13<=count; ++i) {
        if (data.compare(i,7,"B:DISK_") || data.compare(i+8,4,".INF") || data[i+12] ||
            data[i+7]<'A' || data[i+7]>'Z') continue;
        std::string local=path.substr(0,path.find_last_of('/')+1)+data.substr(i+2,10);
        if (exists(("0:/"+local).c_str())) markers.insert(local);
    }
    return markers;
}
std::string inspectVolume(Volume& volume) {
        std::vector<uint8_t> boot(volume.disk.sectorSize);
        require(volume.disk.transfer(0, 1, boot.data(), false), "Cannot read boot sector");
        std::string bootCode(reinterpret_cast<const char*>(boot.data()), boot.size());
        std::string entries;
        bool customTarget = false;
        DIR directory{};
        fatResult(f_opendir(&directory, "0:/"), "Read root directory");
        for (unsigned count = 0; count < 512; ++count) {
            FILINFO info{};
            FRESULT result = f_readdir(&directory, &info);
            if (result != FR_OK) { f_closedir(&directory); fatResult(result, "Read root entry"); }
            if (!info.fname[0]) break;
            std::string name = info.fname;
            if (!entries.empty()) entries += ',';
            entries += "{\"name\":" + jsonText(name) + ",\"directory\":" + ((info.fattrib & AM_DIR) ? "true" : "false") +
                    ",\"size\":" + std::to_string(uint64_t(info.fsize)) + "}";
            if (!(info.fattrib & AM_DIR) && name != "IO.SYS" && name != "MSDOS.SYS" && name != "COMMAND.COM" && name != "KERNEL.SYS") {
                size_t dot = name.find_last_of('.');
                std::string base = dot == std::string::npos ? name : name.substr(0, dot);
                std::string extension = dot == std::string::npos ? "" : name.substr(dot + 1);
                if (base.size() <= 8 && extension.size() <= 3) {
                    std::string token = base + std::string(8 - base.size(), ' ') + extension + std::string(3 - extension.size(), ' ');
                    customTarget |= bootCode.find(token) != std::string::npos;
                }
            }
        }
        f_closedir(&directory);
        std::string programs, batches, configs, paths, files, probes, directories;
        std::set<std::string> seenPaths;
        unsigned visited = 0, scanBudget = 12*1024*1024, scriptBudget = 512*1024;
        std::function<void(const std::string&, unsigned)> scan = [&](const std::string& parent, unsigned depth) {
            require(depth <= 12, "DOS directory tree is too deep");
            DIR folder{};
            fatResult(f_opendir(&folder, ("0:/" + parent).c_str()), "Read game directory");
            try {
                while (true) {
                    FILINFO info{};
                    fatResult(f_readdir(&folder, &info), "Read game entry");
                    if (!info.fname[0]) break;
                    require(++visited <= 8224, "DOS directory contains too many files");
                    std::string path = parent + info.fname;
                    require(seenPaths.insert(path).second, "Duplicate DOS directory entry");
                    if (!paths.empty()) paths += ',';
                    paths += jsonText(path);
                    if (info.fattrib & AM_DIR) {
                        if(!directories.empty()) directories+=',';
                        directories+=jsonText(path);
                        scan(path + "/", depth + 1);
                    }
                    else if (info.fsize) {
                        if(!files.empty())files+=',';
                        files+=jsonText(path);
                        if(path.size()<4)continue;
                        std::string extension = path.substr(path.size() - 4);
                        bool config = !strcmp(info.fname,"CONFIG.SYS");
                        if (config || extension == ".BAT") {
                            require(info.fsize<=65536 && info.fsize<=scriptBudget,"DOS scripts exceed inspection limit");
                            scriptBudget -= info.fsize;
                            auto& list = config ? configs : batches;
                            if (!list.empty()) list += ',';
                            list += "{\"path\":" + jsonText(path) + ",\"text\":" + jsonText(readFile(("0:/" + path).c_str())) + "}";
                        }
                        if (extension == ".BAT" || extension == ".COM" || extension == ".EXE") {
                            if (!programs.empty()) programs += ',';
                            programs += jsonText(path);
                            if (!volume.disk.floppy && extension!=".BAT" && probeDriveB(path,scanBudget).size()>=2) {
                                if (!probes.empty()) probes+=',';
                                probes+=jsonText(path);
                            }
                        }
                    }
                }
            } catch (...) { f_closedir(&folder); throw; }
            f_closedir(&folder);
        };
        scan("", 0);
        require(!volume.disk.inferred || !files.empty(), "Matching FAT copies but no nonempty files in inferred directory");
        bool io = exists("0:/IO.SYS"), dos = exists("0:/MSDOS.SYS");
        bool freedos = exists("0:/KERNEL.SYS");
        bool wantsIo = bootCode.find("IO      SYS") != std::string::npos;
        bool wantsDos = bootCode.find("MSDOS   SYS") != std::string::npos;
        bool wantsKernel = bootCode.find("KERNEL  SYS") != std::string::npos;
        bool msdos = io && (dos || !wantsDos);
        bool needsDos = (wantsIo && !io) || (wantsDos && !dos) || (wantsKernel && !freedos);
        customTarget |= bootCode.find("M-DOS/98 IPL ver.") != std::string::npos && exists("0:/MDOS.98");
        const bool command = exists("0:/COMMAND.COM");
        std::string kind = volume.disk.inferred ? (customTarget ? "custom" : "unknown") :
            ((msdos || freedos) && command && !needsDos) ? "ready" : customTarget ? "custom" :
            (needsDos || ((wantsIo || wantsKernel) && !command)) ? "missing-dos" : "unknown";
        std::string result = "{\"supported\":true,\"format\":" + jsonText(volume.disk.format) + ",\"floppy\":" +
                (volume.disk.floppy ? "true" : "false") + ",\"fat\":" + jsonText(volume.filesystem.fs_type == FS_FAT16 ? "FAT16" : "FAT12") +
                ",\"boot\":" + jsonText(kind) + ",\"system\":" + jsonText(freedos ? "freedos" : msdos ? "msdos" : "") +
                ",\"inferred\":" + (volume.disk.inferred ? "true":"false") +
                ",\"partitions\":" + std::to_string(volume.disk.partitions) + ",\"partition\":" + std::to_string(volume.disk.selected) +
                ",\"partitionTypes\":" + jsonText(volume.disk.partitionTypes) + ",\"directories\":[" + directories + "]" +
                ",\"paths\":[" + paths + "],\"files\":[" + files + "],\"configs\":[" + configs + "],\"driveBProbes\":[" + probes + "]" +
                ",\"sectorSize\":" + std::to_string(volume.disk.sectorSize) + ",\"autoexec\":" + jsonText(readFile("0:/AUTOEXEC.BAT")) +
                ",\"config\":" + jsonText(readFile("0:/CONFIG.SYS")) + ",\"entries\":[" + entries + "],\"programs\":[" + programs + "],\"batches\":[" + batches + "]}";
        return result;
}
}
#ifdef _WIN32
#include "dos_bridge.inc"
#else
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_inspectDisk(JNIEnv* env, jclass, jstring path) {
    std::lock_guard<std::mutex> lock(fatMutex);
    try {
        std::string source=jtext(env,path), result;
        std::vector<unsigned> partitions;
        unsigned chosen;
        {
            Volume volume(source,false,true);
            result=inspectVolume(volume);
            partitions=volume.disk.dosPartitions;
            chosen=volume.disk.selected;
        }
        // FatFs has one global drive. Never mount an additional volume over a live one.
        for (unsigned index:partitions) if(index!=chosen) {
            Volume other(source,false,false,int(index));
        }
        return env->NewStringUTF(result.c_str());
    } catch (const std::exception& error) {
        std::string result = "{\"supported\":false,\"reason\":" + jsonText(error.what()) + "}";
        return env->NewStringUTF(result.c_str());
    }
}
extern "C" JNIEXPORT jstring JNICALL Java_org_necmobile_Native_extractDosDisk(JNIEnv* env, jclass, jstring image, jstring destination) {
    std::lock_guard<std::mutex> lock(fatMutex);
    try {
        const std::string target = jtext(env, destination);
        struct stat info{};
        require(stat(target.c_str(), &info) == 0 && S_ISDIR(info.st_mode), "DOS staging directory does not exist");
        Volume volume(jtext(env, image), false, true);
        require(!volume.disk.inferred,"Inferred disk layout is for inspection only");
        require(volume.disk.floppy || volume.disk.partitions==1, "Cannot combine multiple hard disk partitions");
        require(volume.disk.bytes <= 256ull*1024*1024, "Source volume exceeds 256 MiB");
        std::string entries;
        unsigned visited = 0;
        uint64_t exportedBytes = 0;
        std::function<void(const std::string&, unsigned)> walk = [&](const std::string& parent, unsigned depth) {
            require(depth <= 12, "DOS directory tree is too deep");
            DIR folder{};
            fatResult(f_opendir(&folder, ("0:/" + parent).c_str()), "Read source directory");
            try {
                while (true) {
                    FILINFO entry{};
                    fatResult(f_readdir(&folder, &entry), "Read source entry");
                    if (!entry.fname[0]) break;
                    if (!strcmp(entry.fname, ".") || !strcmp(entry.fname, "..")) continue;
                    require(++visited <= 4096, "DOS image contains too many files");
                    const std::string path = parent + entry.fname;
                    bool directory = (entry.fattrib & AM_DIR) != 0;
                    std::string host = target;
                    if (!directory) {
                        require(entry.fsize <= volume.disk.bytes - exportedBytes, "DOS image has inconsistent file sizes");
                        exportedBytes += entry.fsize;
                        std::vector<char> pattern(target.begin(), target.end());
                        const char suffix[] = "/file-XXXXXX";
                        pattern.insert(pattern.end(), suffix, suffix + sizeof(suffix));
                        FIL source{};
                        fatResult(f_open(&source, ("0:/" + path).c_str(), FA_READ), "Open source file");
                        int output = mkstemp(pattern.data());
                        if (output < 0) { f_close(&source); throw std::runtime_error("Cannot create staged DOS file"); }
                        FILE* stream = fdopen(output, "wb");
                        if (!stream) { ::close(output); f_close(&source); throw std::runtime_error("Cannot open staged DOS file"); }
                        bool copied = true;
                        uint64_t actual = 0;
                        std::array<char,65536> bytes{};
                        while (true) {
                            UINT count = 0;
                            if (f_read(&source, bytes.data(), UINT(bytes.size()), &count) != FR_OK) { copied = false; break; }
                            if (!count) break;
                            actual += count;
                            if (fwrite(bytes.data(), 1, count, stream) != count) { copied = false; break; }
                        }
                        FRESULT closed = f_close(&source);
                        if (fclose(stream)) copied = false;
                        require(copied && closed == FR_OK && actual==entry.fsize, "Cannot finish staged DOS file");
                        host = pattern.data();
                    }
                    if (!entries.empty()) entries += ',';
                    entries += "{\"path\":" + jsonText(path) + ",\"host\":" + jsonText(host) + ",\"directory\":" + (directory ? "true" : "false") + ",\"size\":" + std::to_string(uint64_t(entry.fsize)) + "}";
                    if (directory) walk(path + "/", depth + 1);
                }
            } catch (...) { f_closedir(&folder); throw; }
            f_closedir(&folder);
        };
        walk("", 0);
        return env->NewStringUTF(("[" + entries + "]").c_str());
    } catch (const std::exception& error) { throwJava(env, error); return nullptr; }
}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_prepareFloppy(JNIEnv* env, jclass, jstring input, jstring destination,
        jbyteArray autoexec, jbyteArray config, jobjectArray hosts, jobjectArray names, jbyteArray label) {
    std::lock_guard<std::mutex> lock(fatMutex);
    std::string target = jtext(env, destination);
    bool created = false;
    try {
        require(env->GetArrayLength(hosts) == env->GetArrayLength(names), "Driver file list differs");
        copyDisk(jtext(env, input), target, created);
        Volume volume(target, true, true);
        if (autoexec) {
            requireDosSystem();
            f_chmod("0:/AUTOEXEC.BAT", 0, AM_RDO);
            writeFile("0:/AUTOEXEC.BAT", jbytes(env, autoexec), true);
        }
        if (config) {
            f_chmod("0:/CONFIG.SYS", 0, AM_RDO);
            writeFile("0:/CONFIG.SYS", jbytes(env, config), true);
        }
        if (env->GetArrayLength(hosts)) {
            FRESULT result = f_mkdir("0:/NECMOB");
            if (result != FR_EXIST) fatResult(result, "Create driver directory");
        }
        std::array<char,65536> chunk{};
        for (jsize index = 0; index < env->GetArrayLength(hosts); ++index) {
            auto hostObject = static_cast<jstring>(env->GetObjectArrayElement(hosts, index));
            auto nameObject = static_cast<jbyteArray>(env->GetObjectArrayElement(names, index));
            std::string host = jtext(env, hostObject), name = jbytes(env, nameObject);
            env->DeleteLocalRef(hostObject); env->DeleteLocalRef(nameObject);
            require(!name.empty() && name.find_first_of("/\\:") == std::string::npos && name.find('\0') == std::string::npos && name != "." && name != "..", "Invalid driver name");
            std::ifstream source(host, std::ios::binary);
            require(bool(source), "Cannot read driver");
            FIL file{};
            fatResult(f_open(&file, ("0:/NECMOB/" + name).c_str(), FA_CREATE_ALWAYS | FA_WRITE), "Create driver");
            bool copied = true;
            while (source) {
                source.read(chunk.data(), chunk.size()); UINT count = UINT(source.gcount()), written = 0;
                FRESULT result = f_write(&file, chunk.data(), count, &written);
                if (result != FR_OK || written != count) { copied = false; break; }
            }
            if (source.bad()) copied = false;
            FRESULT closed = f_close(&file);
            require(copied && closed == FR_OK, "Cannot finish driver copy");
        }
        if (label) fatResult(f_setlabel(("0:" + jbytes(env, label)).c_str()), "Set volume label");
        fatResult(f_mount(nullptr, "0:", 0), "Close floppy volume");
        require(fflush(volume.disk.file) == 0 && fsync(fileno(volume.disk.file)) == 0, "Floppy write failed");
    } catch (const std::exception& error) {
        if (created) unlink(target.c_str());
        throwJava(env, error);
    }
}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_updateInstalledStartup(JNIEnv* env, jclass, jstring image, jbyteArray previous, jbyteArray replacement) {
    std::lock_guard<std::mutex> lock(fatMutex);
    const std::string path = jtext(env, image);
    // The private copy contains the player's DOS saves. Publish the updated copy only after sync.
    const std::string temporary = path + ".startup.pending";
    const char* script = "0:/NECMOB/START.BAT";
    try {
        {
            Volume original(path, false);
            if (readFile(script) != jbytes(env, previous)) return;
        }
        unlink(temporary.c_str());
        bool created = false;
        copyDisk(path, temporary, created);
        {
            Volume copy(temporary, true);
            writeFile(script, jbytes(env, replacement), true);
            require(fflush(copy.disk.file) == 0 && fsync(fileno(copy.disk.file)) == 0, "Cannot commit updated startup script");
        }
        require(rename(temporary.c_str(), path.c_str()) == 0, "Cannot replace game disk");
    } catch (const std::exception& error) { unlink(temporary.c_str()); throwJava(env, error); }
}
#include "auxiliary_partition.h"
namespace {
struct ImportFile { std::string host, guest; bool directory; uint64_t size; };

void verifyCopy(const ImportFile& file) {
    FILINFO info{};
    fatResult(f_stat(file.guest.c_str(),&info),"Read back DOS entry");
    require(bool(info.fattrib & AM_DIR)==file.directory,"DOS file type mismatch");
    if (file.directory) return;
    require(file.size==info.fsize,"DOS file length mismatch");
    std::ifstream input(file.host,std::ios::binary);
    FIL out{};
    fatResult(f_open(&out,file.guest.c_str(),FA_READ),"Reopen DOS file");
    std::array<char,16384> src{},dst{};
    bool ok=bool(input);
    for(uint64_t left=file.size; ok && left;) {
        UINT count=UINT(std::min<uint64_t>(left,src.size())),read=0;
        ok=input.read(src.data(),count) && f_read(&out,dst.data(),count,&read)==FR_OK &&
           read==count && !memcmp(src.data(),dst.data(),count);
        left-=count;
    }
    fatResult(f_close(&out),"Close verification file");
    require(ok && input.peek()==EOF && !input.bad(),"DOS read-back mismatch");
}
}
extern "C" JNIEXPORT void JNICALL Java_org_necmobile_Native_buildDosDisk(JNIEnv* env, jclass, jstring input, jstring destination, jobjectArray hosts, jobjectArray names, jbyteArray startup, jbyteArray autoexec, jboolean rootLayout, jboolean auxiliary) {
    std::lock_guard<std::mutex> lock(fatMutex);
    std::string target = jtext(env, destination);
    bool created = false;
    try {
        require(env->GetArrayLength(hosts) == env->GetArrayLength(names), "DOS import file list differs");
        require(rootLayout || (startup && autoexec),"Missing DOS startup scripts");
        std::vector<ImportFile> files;
        const std::string startBytes=startup ? jbytes(env,startup) : "";
        const std::string autoBytes=autoexec ? jbytes(env,autoexec) : "";
        const std::string source=jtext(env,input);
        {
        Volume original(source,false);
        requireDosSystem();
        DWORD available=0; FATFS* fs=nullptr;
        fatResult(f_getfree("0:",&available,&fs),"Read template free space");
        uint64_t cluster=uint64_t(fs->csize)*original.disk.sectorSize;
        auto clusters=[&](uint64_t n){return (n+cluster-1)/cluster;};
        uint64_t needed=clusters(startBytes.size())+clusters(autoBytes.size());
        std::map<std::string,unsigned> folders;
        if (!rootLayout) { folders["0:/NECGAME"]=2; folders["0:/NECMOB"]=3; }
        DIR root{}; FILINFO info{};
        fatResult(f_opendir(&root,"0:/"),"Read template directory");
        unsigned rootCount = rootLayout ? 0 : 2;
        while (true) {
            fatResult(f_readdir(&root,&info),"Check template directory");
            if (!info.fname[0]) break;
            ++rootCount;
        }
        f_closedir(&root);
        if (!rootLayout && !exists("0:/AUTOEXEC.BAT")) ++rootCount;
        for (jsize index = 0; index < env->GetArrayLength(hosts); index++) {
            auto hostObject = static_cast<jstring>(env->GetObjectArrayElement(hosts, index));
            auto nameObject = static_cast<jbyteArray>(env->GetObjectArrayElement(names, index));
            std::string host = jtext(env, hostObject), relative = jbytes(env, nameObject);
            env->DeleteLocalRef(hostObject); env->DeleteLocalRef(nameObject);
            require(!relative.empty() && relative.front() != '/' && relative.find(':') == std::string::npos && relative.find('\0') == std::string::npos, "Invalid DOS file path");
            require(relative!="." && relative.find("./")==std::string::npos && relative.find("//")==std::string::npos && relative.back()!='/',"Invalid DOS path component");
            require(relative != ".." && relative.find("../") == std::string::npos && relative.find("/..") == std::string::npos, "DOS file path escapes game directory");
            // CP932 trail bytes can equal a backslash. Reject actual separators only.
            for(size_t i=0;i<relative.size();i++) {
                unsigned char ch=relative[i];
                if((ch>=0x81 && ch<=0x9f) || (ch>=0xe0 && ch<=0xfc)) {
                    require(++i<relative.size() && uint8_t(relative[i])>=0x40,"Invalid DOS name");
                } else require(ch!='\\' && ch>32,"Invalid DOS path separator");
            }
            std::string guest = (rootLayout ? "0:/" : "0:/NECGAME/") + relative;
            struct stat status{}; require(stat(host.c_str(), &status) == 0, "Game file cannot be read");
            require(S_ISDIR(status.st_mode) || S_ISREG(status.st_mode),"Invalid game file");
            std::string parent=guest.substr(0,guest.rfind('/'));
            if (parent=="0:") {
                require(f_stat(guest.c_str(),&info)==FR_NO_FILE,"Root file conflicts with DOS system");
                ++rootCount;
            } else ++folders[parent];
            bool directory=S_ISDIR(status.st_mode);
            if (directory) folders[guest]+=2; else needed+=clusters(status.st_size);
            files.push_back({host,guest,directory,uint64_t(status.st_size)});
        }
        for(const auto& folder:folders) needed+=clusters(32ull*folder.second);
        require(needed<=available && rootCount<=fs->n_rootdir,"DOS disk has insufficient clusters or root entries");
        }
        copyDisk(source, target, created);
        {
        std::array<char,65536> chunk{};
        Volume volume(target, true);
        requireDosSystem();
        if (!rootLayout) {
            fatResult(f_mkdir("0:/NECGAME"), "Cannot create NECGAME");
            fatResult(f_mkdir("0:/NECMOB"), "Cannot create NECMOB");
        }
        for (const auto& item:files) {
            const auto& host=item.host;
            const auto& guest=item.guest;
            if (item.directory) { fatResult(f_mkdir(guest.c_str()), "Create game directory"); continue; }
            FIL file{}; fatResult(f_open(&file, guest.c_str(), FA_CREATE_NEW | FA_WRITE), "Create game file");
            std::ifstream content(host, std::ios::binary); bool good = bool(content);
            while (good && content) {
                content.read(chunk.data(), chunk.size()); UINT count = UINT(content.gcount()), written = 0;
                FRESULT result = f_write(&file, chunk.data(), count, &written);
                if (result != FR_OK || written != count) good = false;
            }
            if (content.bad()) good = false;
            FRESULT close = f_close(&file);
            if (!good || close != FR_OK) throw std::runtime_error("Game file write failed or DOS disk is full: " + host);
        }
        if (!rootLayout) {
            writeFile("0:/NECMOB/START.BAT", startBytes, false);
            f_chmod("0:/AUTOEXEC.BAT", 0, AM_RDO);
            writeFile("0:/AUTOEXEC.BAT", autoBytes, true);
        }
        fatResult(f_mount(nullptr, "0:", 0), "Close DOS volume");
        require(fflush(volume.disk.file) == 0 && fsync(fileno(volume.disk.file)) == 0, "Commit DOS hard disk failed");
        }
        if (auxiliary) appendAuxiliary(target);
        Volume check(target,false);
        requireDosSystem();
        for(const auto& file:files) verifyCopy(file);
        if (!rootLayout) require(readFile("0:/NECMOB/START.BAT")==startBytes &&
                readFile("0:/AUTOEXEC.BAT")==autoBytes,"DOS startup verification failed");
        // The writable handle was synced before reopening the logical image.
    } catch (const std::exception& error) {
        if (created) unlink(target.c_str());
        throwJava(env, error);
    }
}
#endif
