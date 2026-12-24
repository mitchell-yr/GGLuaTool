#include <stdio.h>
#include <unistd.h>
#include <stdlib.h>
#include <thread>
#include <fcntl.h>
#include <dirent.h>
#include <pthread.h>
#include <math.h>
#include <iostream>
#include <string.h>
#include <stdio.h>
#include <assert.h>
#include <stdint.h>
#include <atomic>
#include <errno.h>

struct MAPS
{
	long int addr;
	long int taddr;
	struct MAPS *next;
};
struct RESULT
{
	long int addr;
	struct RESULT *next;
};
struct FREEZE
{
	long int addr;				// 地址
	char *value;				// 值
	int type;					// 类型
	struct FREEZE *next;		// 指向下一节点的指针
};
#define LEN sizeof(struct MAPS)
#define FRE sizeof(struct FREEZE)
typedef struct MAPS *PMAPS;		// 存储maps的链表
typedef struct RESULT *PRES;	// 存储结果的链表
typedef struct FREEZE *PFREEZE;	// 存储冻结的数据的链表
typedef int TYPE;
typedef int RANGE;
typedef int COUNT;
typedef int COLOR;
typedef long int OFFSET;
typedef long int ADDRESS;
typedef char PACKAGENAME;
typedef unsigned char     uint8;
typedef uint32_t          uint32;
enum type{ DWORD, FLOAT, BYTE};
enum Range
{
	ALL,						// 所有内存
	B_BAD,						// B内存
	C_ALLOC,					// Ca内存
	C_BSS,						// Cb内存
	C_DATA,						// Cd内存
	C_HEAP,						// Ch内存
	JAVA_HEAP,					// Jh内存
	A_ANONMYOUS,				// A内存
	CODE_SYSTEM,				// Xs内存
	STACK,						// S内存
	ASHMEM						// As内存
};
enum Color
{
	COLOR_SILVERY,				// 银色
	COLOR_RED,					// 红色
	COLOR_GREEN,				// 绿色
	COLOR_YELLOW,				// 黄色
	COLOR_DARK_BLUE,			// 蓝色
	COLOR_PINK,					// 粉色
	COLOR_SKY_BLUE,				// 天蓝
	COLOR_WHITE					// 白色
};
static uint8 alphabet_map[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
static uint8 reverse_map[] =
{
     255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255,
     255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255,
     255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 255, 62, 255, 255, 255, 63,
     52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 255, 255, 255, 255, 255, 255,
     255,  0,  1,  2,  3,  4,  5,  6,  7,  8,  9, 10, 11, 12, 13, 14,
     15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 255, 255, 255, 255, 255,
     255, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40,
     41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 255, 255, 255, 255, 255
};
PMAPS Res = NULL;				// 全局buff(保存数据的地方)
PFREEZE Pfreeze = NULL;			// 用于存储冻结的数据
PFREEZE pEnd = NULL;
PFREEZE pNew = NULL;
int FreezeCount = 0;			// 冻结数据个数
std::atomic<int> Freeze(0);			// 开关（冻结线程会读取）
int FreezeStarted = 0;			// 是否有可 join 的冻结线程
int ttt = 0;
pthread_t pth;
pthread_t FrT;
char Fbm[64];					// 包名
long int delay = 30000;			// 冻结延迟,默认30000us
int ResCount = 0;				// 结果数量
TYPE ResultType = DWORD;			// 当前 Res 链表的值类型
int MemorySearchRange = 0;		// 0为所有
int SetTextColor(int color);// 设置文本颜色
int getRoot(char **argv);		// 确认 root 身份（不做自动提权）
int getPID(char bm[64]);		// 获取pid
void SetTar(char* pName); 		//设置全局目标进程 必须最先设置，不然此插件不生效
int SetSearchRange(int type);	// 设置搜索范围
PMAPS readmaps(int type);		// 读取maps文件
PMAPS readmaps_all();			// 读取maps文件
PMAPS readmaps_bad();			// 读取maps文件
PMAPS readmaps_c_alloc();		// 读取maps文件
PMAPS readmaps_c_bss();			// 读取maps文件
PMAPS readmaps_c_data();		// 读取maps文件
PMAPS readmaps_c_heap();		// 读取maps文件
PMAPS readmaps_java_heap();		// 读取maps文件
PMAPS readmaps_a_anonmyous();	// 读取maps文件
PMAPS readmaps_code_system();	// 读取maps文件
PMAPS readmaps_stack();			// 读取maps文件
PMAPS readmaps_ashmem();		// 读取maps文件

void BaseAddressSearch(char *value, int *gs, int type, long int BaseAddr);	// 基址搜索
PMAPS BaseAddressSearch_DWORD(int value, int *gs, long int BaseAddr, PMAPS pMap);	// DWORD
PMAPS BaseAddressSearch_FLOAT(float value, int *gs, long int BaseAddr, PMAPS pMap);	// FLOAT

void RangeMemorySearch(char *from_value, char *to_value, int *gs, int type);	// 范围搜索
PMAPS RangeMemorySearch_DWORD(int from_value, int to_value, int *gs, PMAPS pMap);	// DWORD
PMAPS RangeMemorySearch_FLOAT(float from_value, float to_value, int *gs, PMAPS pMap);	// FLOAT

void MemorySearch(char *value, int *gs, int TYPE);	// 类型搜索,这里value需要传入一个地址
PMAPS MemorySearch_DWORD(int value, int *gs, PMAPS pMap);	// 内存搜索DWORD
PMAPS MemorySearch_FLOAT(float value, int *gs, PMAPS pMap);	// 内存搜索FLOAT

void MemoryOffset(char *value, long int offset, int *gs, int type);	// 搜索偏移
PMAPS MemoryOffset_DWORD(int value, long int offset, PMAPS pBuff, int *gs);	// 搜索偏移DWORD
PMAPS MemoryOffset_FLOAT(float value, long int offset, PMAPS pBuff, int *gs);	// 搜索偏移FLOAT

void RangeMemoryOffset(char *from_value, char *to_value, long int offset, int *gs, int type);	// 范围偏移
PMAPS RangeMemoryOffset_DWORD(int from_value, int to_value, long int offset, PMAPS pBuff, int *gs);	// 搜索偏移DWORD
PMAPS RangeMemoryOffset_FLOAT(float from_value, float to_value, long int offset, PMAPS pBuff, int *gs);	// 搜索偏移FLOAT

void MemoryWrite(char *value, long int offset, int type);	// 内存写入
int MemoryWrite_DWORD(int value, PMAPS pBuff, long int offset);	// 内存写入DWORD
int MemoryWrite_FLOAT(float value, PMAPS pBuff, long int offset);	// 内存写入FLOAT

// 写入全部结果并登记冻结，随后启动冻结线程（不会永久阻塞调用者）
void MemoryWrite_Fr(char* value, OFFSET offset, TYPE type); //写入并冻结
int MemoryWrite_DWORD_Fr(int value, PMAPS pBuff, OFFSET offset); //写入整数并冻结
int MemoryWrite_FLOAT_Fr(float value, PMAPS pBuff, OFFSET offset); //写入单浮点并冻结


int GetAddress(long int addr, TYPE type); //读内存（返回 DWORD/BYTE 值或 FLOAT 的位模式）
int ReadAddress(long int addr, TYPE type); // 读内存（GetAddress 别名）
int GetAddress_DWORD(ADDRESS addr); //读整数
float GetAddress_FLOAT(ADDRESS addr); //读单浮点
int GetAddress_BYTE(ADDRESS addr);
PMAPS MemorySearch_BYTE(int value, COUNT * gs, PMAPS pMap);
PMAPS MemoryOffset_BYTE(int value, OFFSET offset, PMAPS pBuff, COUNT * gs);

void *SearchAddress(long int addr);	// 搜索地址中的值,返回一个指针
int WriteAddress(long int addr, void *value, int type);	// 修改地址中的值
void BypassGameSafe();			// 绕过游戏保护
void ReGameSafe(char *bm);		// 恢复游戏保护
void Print();					// 打印Res里面的内容
void ClearResults();			// 清除链表,释放空间
void ClearMaps(PMAPS pMap);		// 清空maps
int isapkinstalled(char *bm);	// 检测应用是否安装
int isapkrunning(char *bm);		// 检测应用是否运行
int killprocess(char *bm);		// 杀掉进程
char GetProcessState(char *bm);	// 获取进程状态
int killGG();					// 杀掉GG修改器
int killXs();					// 杀XS
int uninstallapk(char *bm);		// 静默卸载软件
int installapk(char *lj);		// 静默安装软件
int rebootsystem();				// 重启系统(手机)
int PutDate();					// 输出系统日期
int GetDate(char *date);		// 获取系统时间
PMAPS GetResults();				// 获取结果,返回头指针
int AddFreezeItem_All(char *Value, int type, long int offset);	// 冻结所有结果
int AddFreezeItem(long int addr, char *value, int type, long int offset);	// 增加冻结数据
int AddFreezeItem_DWORD(long int addr, char *value);	// DWORD
int AddFreezeItem_FLOAT(long int addr, char *value);	// FLOAT
int RemoveFreezeItem(long int addr);	// 清除固定冻结数据
int RemoveFreezeItem_All();		// 清空所有冻结数据
int StartFreeze();				// 开始冻结
int StopFreeze();				// 停止冻结
int SetFreezeDelay(long int De);// 设置冻结延迟
int PrintFreezeItems();			// 打印冻结表

int iPID;						// 读写目标PID
char* iPackage;					// 读写目标包名

static int mt_open_mem(void)
{
	if (iPID <= 0) return -1;
	char path[64];
	snprintf(path, sizeof(path), "/proc/%d/mem", iPID);
	int fd = open(path, O_RDWR);
	if (fd < 0) fprintf(stderr, "MemoryTools: cannot open %s: %s\n", path, strerror(errno));
	return fd;
}

static int mt_read_mem(int fd, void *buffer, size_t length, long int address)
{
	unsigned char *p = (unsigned char *)buffer;
	size_t done = 0;
	while (done < length)
	{
		ssize_t got = pread64(fd, p + done, length - done, (off64_t)(address + (long int)done));
		if (got <= 0) return -1;
		done += (size_t)got;
	}
	return 0;
}

static int mt_write_mem(int fd, const void *buffer, size_t length, long int address)
{
	const unsigned char *p = (const unsigned char *)buffer;
	size_t done = 0;
	while (done < length)
	{
		ssize_t put = pwrite64(fd, p + done, length - done, (off64_t)(address + (long int)done));
		if (put <= 0) return -1;
		done += (size_t)put;
	}
	return 0;
}


int SetTextColor(COLOR color)
{
	switch (color)
	{
	case COLOR_SILVERY:printf("\033[30;1m"); break;
	case COLOR_RED:printf("\033[31;1m"); break;
	case COLOR_GREEN:printf("\033[32;1m"); break;
	case COLOR_YELLOW:printf("\033[33;1m"); break;
	case COLOR_DARK_BLUE:printf("\033[34;1m"); break;
	case COLOR_PINK:printf("\033[35;1m"); break;
	case COLOR_SKY_BLUE:printf("\033[36;1m"); break;
	case COLOR_WHITE:printf("\033[37;1m"); break;
	default:printf("\033[37;1m"); break;
	}
	return 0;
}

int getRoot(char **argv)
{
	(void)argv;
	if (geteuid() == 0) return 0;
	fprintf(stderr, "MemoryTools: root is required; start this program through su.\n");
	return -1;
}

int getPID(PACKAGENAME * PackageName)
{
	if (PackageName == NULL || PackageName[0] == '\0') return 0;
	DIR *dir = opendir("/proc");
	if (dir == NULL) return 0;
	int found = 0;
	struct dirent *ptr = NULL;
	while ((ptr = readdir(dir)) != NULL)
	{
		if (ptr->d_name[0] < '1' || ptr->d_name[0] > '9') continue;
		char *end = NULL;
		long pid = strtol(ptr->d_name, &end, 10);
		if (end == ptr->d_name || *end != '\0' || pid <= 0) continue;
		char filepath[64];
		snprintf(filepath, sizeof(filepath), "/proc/%ld/cmdline", pid);
		FILE *fp = fopen(filepath, "r");
		if (fp == NULL) continue;
		char filetext[128] = {0};
		size_t got = fread(filetext, 1, sizeof(filetext) - 1, fp);
		fclose(fp);
		if (got > 0 && strcmp(filetext, PackageName) == 0)
		{
			found = (int)pid;
			break;
		}
	}
	closedir(dir);
	return found;
}

int SetSearchRange(TYPE type)
{
	switch (type)
	{
	case ALL:MemorySearchRange = 0; break;
	case B_BAD:MemorySearchRange = 1; break;
	case C_ALLOC:MemorySearchRange = 2; break;
	case C_BSS:MemorySearchRange = 3; break;
	case C_DATA:MemorySearchRange = 4; break;
	case C_HEAP:MemorySearchRange = 5; break;
	case JAVA_HEAP:MemorySearchRange = 6; break;
	case A_ANONMYOUS:MemorySearchRange = 7; break;
	case CODE_SYSTEM:MemorySearchRange = 8; break;
	case STACK:MemorySearchRange = 9; break;
	case ASHMEM:MemorySearchRange = 10; break;
	default:printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
	return 0;
}

PMAPS readmaps(TYPE type)
{
	PMAPS pMap = NULL;
	switch (type)
	{
	case ALL:pMap = readmaps_all(); break;
	case B_BAD:pMap = readmaps_bad(); break;
	case C_ALLOC:pMap = readmaps_c_alloc(); break;
	case C_BSS:pMap = readmaps_c_bss(); break;
	case C_DATA:pMap = readmaps_c_data(); break;
	case C_HEAP:pMap = readmaps_c_heap(); break;
	case JAVA_HEAP:pMap = readmaps_java_heap(); break;
	case A_ANONMYOUS:pMap = readmaps_a_anonmyous(); break;
	case CODE_SYSTEM:pMap = readmaps_code_system(); break;
	case STACK:pMap = readmaps_stack(); break;
	case ASHMEM:pMap = readmaps_ashmem(); break;
	default: printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
	if (pMap == NULL){ return 0;}
	return pMap;
}

PMAPS readmaps_all()
{
	PMAPS pHead = NULL;
	PMAPS pNew;
	PMAPS pEnd;
	pEnd = pNew = (PMAPS) malloc(LEN);
	FILE *fp;
	int i = 0, flag = 1;
	char lj[64], buff[256];
	sprintf(lj, "/proc/%d/maps", iPID);
	fp = fopen(lj, "r");
	if (fp == NULL)
	{
		puts("内存分析错误");
		free(pNew); return NULL;
	}
	while (!feof(fp))
	{
		fgets(buff, sizeof(buff), fp);	// 读取一行
		if (strstr(buff, "rw") != NULL && !feof(fp))
		{
			sscanf(buff, "%lx-%lx", &pNew->addr, &pNew->taddr);
			// 这里使用lx是为了能成功读取特别长的地址
			flag = 1;
		}
		else
		{
			flag = 0;
		}
		if (flag == 1)
		{
			i++;
			if (i == 1)
			{
				pNew->next = NULL;
				pEnd = pNew;
				pHead = pNew;
			}
			else
			{
				pNew->next = NULL;
				pEnd->next = pNew;
				pEnd = pNew;
			}
			pNew = (PMAPS) malloc(LEN);	// 分配内存
		}
	}
	free(pNew);					// 将多余的空间释放
	fclose(fp);					// 关闭文件指针
	return pHead;
}

PMAPS readmaps_bad()
{
	PMAPS pHead = NULL;
	PMAPS pNew = NULL;
	PMAPS pEnd = NULL;
	pEnd = pNew = (PMAPS) malloc(LEN);
	FILE *fp;
	int i = 0, flag = 1;
	char lj[64], buff[256];
	sprintf(lj, "/proc/%d/maps", iPID);
	fp = fopen(lj, "r");
	if (fp == NULL)
	{
		puts("内存分析错误");
		free(pNew); return NULL;
	}
	while (!feof(fp))
	{
		fgets(buff, sizeof(buff), fp);	// 读取一行
		if (strstr(buff, "rw") != NULL && !feof(fp) && strstr(buff, "kgsl-3d0"))
		{
			sscanf(buff, "%lx-%lx", &pNew->addr, &pNew->taddr);
			// 这里使用lx是为了能成功读取特别长的地址
			flag = 1;
		}
		else
		{
			flag = 0;
		}
		if (flag == 1)
		{
			i++;
			if (i == 1)
			{
				pNew->next = NULL;
				pEnd = pNew;
				pHead = pNew;
			}
			else
			{
				pNew->next = NULL;
				pEnd->next = pNew;
				pEnd = pNew;
			}
			pNew = (PMAPS) malloc(LEN);	// 分配内存
		}
	}
	free(pNew);					// 将多余的空间释放
	fclose(fp);					// 关闭文件指针
	return pHead;
}

PMAPS readmaps_c_alloc()
{
	PMAPS pHead = NULL;
	PMAPS pNew = NULL;
	PMAPS pEnd = NULL;
	pEnd = pNew = (PMAPS) malloc(LEN);
	FILE *fp;
	int i = 0, flag = 1;
	char lj[64], buff[256];
	sprintf(lj, "/proc/%d/maps", iPID);
	fp = fopen(lj, "r");
	if (fp == NULL)
	{
		puts("内存分析错误");
		free(pNew); return NULL;
	}
	while (!feof(fp))
	{
		fgets(buff, sizeof(buff), fp);	// 读取一行
		if (strstr(buff, "rw") != NULL && !feof(fp) && strstr(buff, "[anon:libc_malloc]"))
		{
			sscanf(buff, "%lx-%lx", &pNew->addr, &pNew->taddr);
			// 这里使用lx是为了能成功读取特别长的地址
			flag = 1;
		}
		else
		{
			flag = 0;
		}
		if (flag == 1)
		{
			i++;
			if (i == 1)
			{
				pNew->next = NULL;
				pEnd = pNew;
				pHead = pNew;
			}
			else
			{
				pNew->next = NULL;
				pEnd->next = pNew;
				pEnd = pNew;
			}
			pNew = (PMAPS) malloc(LEN);	// 分配内存
		}
	}
	free(pNew);					// 将多余的空间释放
	fclose(fp);					// 关闭文件指针
	return pHead;
}

PMAPS readmaps_c_bss()
{
	PMAPS pHead = NULL;
	PMAPS pNew = NULL;
	PMAPS pEnd = NULL;
	pEnd = pNew = (PMAPS) malloc(LEN);
	FILE *fp;
	int i = 0, flag = 1;
	char lj[64], buff[256];
	sprintf(lj, "/proc/%d/maps", iPID);
	fp = fopen(lj, "r");
	if (fp == NULL)
	{
		puts("内存分析错误");
		free(pNew); return NULL;
	}
	while (!feof(fp))
	{
		fgets(buff, sizeof(buff), fp);	// 读取一行
		if (strstr(buff, "rw") != NULL && !feof(fp) && strstr(buff, "[anon:.bss]"))
		{
			sscanf(buff, "%lx-%lx", &pNew->addr, &pNew->taddr);
			// 这里使用lx是为了能成功读取特别长的地址
			flag = 1;
		}
		else
		{
			flag = 0;
		}
		if (flag == 1)
		{
			i++;
			if (i == 1)
			{
				pNew->next = NULL;
				pEnd = pNew;
				pHead = pNew;
			}
			else
			{
				pNew->next = NULL;
				pEnd->next = pNew;
				pEnd = pNew;
			}
			pNew = (PMAPS) malloc(LEN);	// 分配内存
		}
	}
	free(pNew);					// 将多余的空间释放
	fclose(fp);					// 关闭文件指针
	return pHead;
}

PMAPS readmaps_c_data()
{
	PMAPS pHead = NULL;
	PMAPS pNew = NULL;
	PMAPS pEnd = NULL;
	pEnd = pNew = (PMAPS) malloc(LEN);
	FILE *fp;
	int i = 0, flag = 1;
	char lj[64], buff[256];
	sprintf(lj, "/proc/%d/maps", iPID);
	fp = fopen(lj, "r");
	if (fp == NULL)
	{
		puts("内存分析错误");
		free(pNew); return NULL;
	}
	while (!feof(fp))
	{
		fgets(buff, sizeof(buff), fp);	// 读取一行
		if (strstr(buff, "rw") != NULL && !feof(fp) && strstr(buff, "/data/app/"))
		{
			sscanf(buff, "%lx-%lx", &pNew->addr, &pNew->taddr);
			// 这里使用lx是为了能成功读取特别长的地址
			flag = 1;
		}
		else
		{
			flag = 0;
		}
		if (flag == 1)
		{
			i++;
			if (i == 1)
			{
				pNew->next = NULL;
				pEnd = pNew;
				pHead = pNew;
			}
			else
			{
				pNew->next = NULL;
				pEnd->next = pNew;
				pEnd = pNew;
			}
			pNew = (PMAPS) malloc(LEN);	// 分配内存
		}
	}
	free(pNew);					// 将多余的空间释放
	fclose(fp);					// 关闭文件指针
	return pHead;
}
int hunxiao(char* t){(void)t;return 0;}
PMAPS readmaps_c_heap()
{
	PMAPS pHead = NULL;
	PMAPS pNew = NULL;
	PMAPS pEnd = NULL;
	pEnd = pNew = (PMAPS) malloc(LEN);
	FILE *fp;
	int i = 0, flag = 1;
	char lj[64], buff[256];
	sprintf(lj, "/proc/%d/maps", iPID);
	fp = fopen(lj, "r");
	if (fp == NULL)
	{
		puts("内存分析错误");
		free(pNew); return NULL;
	}
	while (!feof(fp))
	{
		fgets(buff, sizeof(buff), fp);	// 读取一行
		if (strstr(buff, "rw") != NULL && !feof(fp) && strstr(buff, "[heap]"))
		{
			sscanf(buff, "%lx-%lx", &pNew->addr, &pNew->taddr);
			// 这里使用lx是为了能成功读取特别长的地址
			flag = 1;
		}
		else
		{
			flag = 0;
		}
		if (flag == 1)
		{
			i++;
			if (i == 1)
			{
				pNew->next = NULL;
				pEnd = pNew;
				pHead = pNew;
			}
			else
			{
				pNew->next = NULL;
				pEnd->next = pNew;
				pEnd = pNew;
			}
			pNew = (PMAPS) malloc(LEN);	// 分配内存
		}
	}
	free(pNew);					// 将多余的空间释放
	fclose(fp);					// 关闭文件指针
	return pHead;
}

PMAPS readmaps_java_heap()
{
	PMAPS pHead = NULL;
	PMAPS pNew = NULL;
	PMAPS pEnd = NULL;
	pEnd = pNew = (PMAPS) malloc(LEN);
	FILE *fp;
	int i = 0, flag = 1;
	char lj[64], buff[256];
	sprintf(lj, "/proc/%d/maps", iPID);
	fp = fopen(lj, "r");
	if (fp == NULL)
	{
		puts("内存分析错误");
		free(pNew); return NULL;
	}
	while (!feof(fp))
	{
		fgets(buff, sizeof(buff), fp);	// 读取一行
		if (strstr(buff, "rw") != NULL && !feof(fp) && strstr(buff, "/dev/ashmem/"))
		{
			sscanf(buff, "%lx-%lx", &pNew->addr, &pNew->taddr);
			// 这里使用lx是为了能成功读取特别长的地址
			flag = 1;
		}
		else
		{
			flag = 0;
		}
		if (flag == 1)
		{
			i++;
			if (i == 1)
			{
				pNew->next = NULL;
				pEnd = pNew;
				pHead = pNew;
			}
			else
			{
				pNew->next = NULL;
				pEnd->next = pNew;
				pEnd = pNew;
			}
			pNew = (PMAPS) malloc(LEN);	// 分配内存
		}
	}
	free(pNew);					// 将多余的空间释放
	fclose(fp);					// 关闭文件指针
	return pHead;
}

PMAPS readmaps_a_anonmyous()
{
	PMAPS pHead = NULL;
	PMAPS pNew = NULL;
	PMAPS pEnd = NULL;
	pEnd = pNew = (PMAPS) malloc(LEN);
	FILE *fp;
	int i = 0, flag = 1;
	char lj[64], buff[256];
	sprintf(lj, "/proc/%d/maps", iPID);
	fp = fopen(lj, "r");
	if (fp == NULL)
	{
		puts("内存分析错误");
		free(pNew); return NULL;
	}
	while (!feof(fp))
	{
		fgets(buff, sizeof(buff), fp);	// 读取一行
		if (strstr(buff, "rw") != NULL && !feof(fp) && (strlen(buff) < 42))
		{
			sscanf(buff, "%lx-%lx", &pNew->addr, &pNew->taddr);
			// 这里使用lx是为了能成功读取特别长的地址
			flag = 1;
		}
		else
		{
			flag = 0;
		}
		if (flag == 1)
		{
			i++;
			if (i == 1)
			{
				pNew->next = NULL;
				pEnd = pNew;
				pHead = pNew;
			}
			else
			{
				pNew->next = NULL;
				pEnd->next = pNew;
				pEnd = pNew;
			}
			pNew = (PMAPS) malloc(LEN);	// 分配内存
		}
	}
	free(pNew);					// 将多余的空间释放
	fclose(fp);					// 关闭文件指针
	return pHead;
}

PMAPS readmaps_code_system()
{
	PMAPS pHead = NULL;
	PMAPS pNew = NULL;
	PMAPS pEnd = NULL;
	pEnd = pNew = (PMAPS) malloc(LEN);
	FILE *fp;
	int i = 0, flag = 1;
	char lj[64], buff[256];
	sprintf(lj, "/proc/%d/maps", iPID);
	fp = fopen(lj, "r");
	if (fp == NULL)
	{
		puts("内存分析错误");
		free(pNew); return NULL;
	}
	while (!feof(fp))
	{
		fgets(buff, sizeof(buff), fp);	// 读取一行
		if (strstr(buff, "rw") != NULL && !feof(fp) && strstr(buff, "/system"))
		{
			sscanf(buff, "%lx-%lx", &pNew->addr, &pNew->taddr);
			// 这里使用lx是为了能成功读取特别长的地址
			flag = 1;
		}
		else
		{
			flag = 0;
		}
		if (flag == 1)
		{
			i++;
			if (i == 1)
			{
				pNew->next = NULL;
				pEnd = pNew;
				pHead = pNew;
			}
			else
			{
				pNew->next = NULL;
				pEnd->next = pNew;
				pEnd = pNew;
			}
			pNew = (PMAPS) malloc(LEN);	// 分配内存
		}
	}
	free(pNew);					// 将多余的空间释放
	fclose(fp);					// 关闭文件指针
	return pHead;
}

PMAPS readmaps_stack()
{
	PMAPS pHead = NULL;
	PMAPS pNew = NULL;
	PMAPS pEnd = NULL;
	pEnd = pNew = (PMAPS) malloc(LEN);
	FILE *fp;
	int i = 0, flag = 1;
	char lj[64], buff[256];
	sprintf(lj, "/proc/%d/maps", iPID);
	fp = fopen(lj, "r");
	if (fp == NULL)
	{
		puts("内存分析错误");
		free(pNew); return NULL;
	}
	while (!feof(fp))
	{
		fgets(buff, sizeof(buff), fp);	// 读取一行
		if (strstr(buff, "rw") != NULL && !feof(fp) && strstr(buff, "[stack]"))
		{
			sscanf(buff, "%lx-%lx", &pNew->addr, &pNew->taddr);
			// 这里使用lx是为了能成功读取特别长的地址
			flag = 1;
		}
		else
		{
			flag = 0;
		}
		if (flag == 1)
		{
			i++;
			if (i == 1)
			{
				pNew->next = NULL;
				pEnd = pNew;
				pHead = pNew;
			}
			else
			{
				pNew->next = NULL;
				pEnd->next = pNew;
				pEnd = pNew;
			}
			pNew = (PMAPS) malloc(LEN);	// 分配内存
		}
	}
	free(pNew);					// 将多余的空间释放
	fclose(fp);					// 关闭文件指针
	return pHead;
}

PMAPS readmaps_ashmem()
{
	PMAPS pHead = NULL;
	PMAPS pNew = NULL;
	PMAPS pEnd = NULL;
	pEnd = pNew = (PMAPS) malloc(LEN);
	FILE *fp;
	int i = 0, flag = 1;
	char lj[64], buff[256];
	sprintf(lj, "/proc/%d/maps", iPID);
	fp = fopen(lj, "r");
	if (fp == NULL)
	{
		puts("内存分析错误");
		free(pNew); return NULL;
	}
	while (!feof(fp))
	{
		fgets(buff, sizeof(buff), fp);	// 读取一行
		if (strstr(buff, "rw") != NULL && !feof(fp) && strstr(buff, "/dev/ashmem/")
			&& !strstr(buff, "dalvik"))
		{
			sscanf(buff, "%lx-%lx", &pNew->addr, &pNew->taddr);
			// 这里使用lx是为了能成功读取特别长的地址
			flag = 1;
		}
		else
		{
			flag = 0;
		}
		if (flag == 1)
		{
			i++;
			if (i == 1)
			{
				pNew->next = NULL;
				pEnd = pNew;
				pHead = pNew;
			}
			else
			{
				pNew->next = NULL;
				pEnd->next = pNew;
				pEnd = pNew;
			}
			pNew = (PMAPS) malloc(LEN);	// 分配内存
		}
	}
	free(pNew);					// 将多余的空间释放
	fclose(fp);					// 关闭文件指针
	return pHead;
}

void Print()
{
	PMAPS temp = Res;
	int i;
	for (i = 0; i < ResCount && temp != NULL; i++)
	{
		if (ResultType == FLOAT)
			printf("No.%d Address: 0x%lX, Value: %g\n", i, temp->addr, GetAddress_FLOAT((ADDRESS)temp->addr));
		else if (ResultType == BYTE)
			printf("No.%d Address: 0x%lX, Value: %u\n", i, temp->addr,
				(unsigned int)(unsigned char)GetAddress_BYTE((ADDRESS)temp->addr));
		else
			printf("No.%d Address: 0x%lX, Value: %u\n", i, temp->addr,
				(unsigned int)GetAddress_DWORD((ADDRESS)temp->addr));
		temp = temp->next;		// 指向下一个节点
	}
}
void Next()
{
	if (Res != NULL)
	{
		PMAPS old = Res;
		Res = Res->next;
		free(old);
		if (ResCount > 0) ResCount -= 1;
	}
}

void ClearResults()				// 清空
{
	PMAPS pTemp = Res;
	while (pTemp != NULL)
	{
		PMAPS pNext = pTemp->next;
		free(pTemp);
		pTemp = pNext;
	}
	Res = NULL;
	ResCount = 0;
}

void ClearMaps(PMAPS pMap)			// 清空 maps 链表
{
	while (pMap != NULL)
	{
		PMAPS pNext = pMap->next;
		free(pMap);
		pMap = pNext;
	}
}

void BaseAddressSearch(char *value, COUNT * gs, TYPE type, ADDRESS BaseAddr)
{
	if (gs == NULL) return;
	*gs = 0;
	PMAPS pHead = NULL;
	PMAPS pMap = NULL;
	switch (MemorySearchRange)
	{
	case ALL: pMap = readmaps(ALL); break;
	case B_BAD: pMap = readmaps(B_BAD); break;
	case C_ALLOC: pMap = readmaps(C_ALLOC); break;
	case C_BSS: pMap = readmaps(C_BSS); break;
	case C_DATA: pMap = readmaps(C_DATA); break;
	case C_HEAP: pMap = readmaps(C_HEAP); break;
	case JAVA_HEAP: pMap = readmaps(JAVA_HEAP); break;
	case A_ANONMYOUS: pMap = readmaps(A_ANONMYOUS); break;
	case CODE_SYSTEM: pMap = readmaps(CODE_SYSTEM); break;
	case STACK: pMap = readmaps(STACK); break;
	case ASHMEM: pMap = readmaps(ASHMEM); break;
	default:
		printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
	if (pMap == NULL)
	{
		puts("初始化错误");
		return (void)0;
	}
	switch (type)
	{
	case DWORD: pHead = BaseAddressSearch_DWORD(atoi(value), gs, BaseAddr, pMap); break;
	case FLOAT: pHead = BaseAddressSearch_FLOAT(atof(value), gs, BaseAddr, pMap); break;
	default: printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
	ClearMaps(pMap);
	if (pHead == NULL)
	{
		ClearResults();
		ResultType = type;
		return (void)0;
	}
	ClearResults();
	ResCount = *gs;
	Res = pHead;				// Res指针指向链表
	ResultType = type;
}

PMAPS BaseAddressSearch_DWORD(int value, COUNT * gs, ADDRESS BaseAddr, PMAPS pMap)
{
	*gs = 0;
	// printf("BaseAddress:%lX\n",BaseAddr);
	
	PMAPS e, n;
	e = n = (PMAPS) malloc(LEN);
	PMAPS pBuff = n;
	int iCount = 0;
	long int c, ADDR;
	int handle;
	char lj[64];
	sprintf(lj, "/proc/%d/mem", iPID);
	handle = mt_open_mem();
	if (handle < 0) { free(n); return NULL; }
	lseek(handle, 0, SEEK_SET);
	int readValue = 0;
	PMAPS pTemp = pMap;
	while (pTemp != NULL)
	{
		c = (pTemp->taddr - pTemp->addr) / 4096;
		for (int j = 0; j < c; j++)
		{
			ADDR = pTemp->addr + j * 4096 + BaseAddr;
			if (mt_read_mem(handle, &readValue, sizeof(readValue), ADDR) == 0 && readValue == value)
			{
				iCount++;
				*gs += 1;
				ResCount += 1;
				n->addr = ADDR;
				// printf("addr:%lx,val:%d,buff=%d\n",n->addr,value,buff[i]);
				if (iCount == 1)
				{
					n->next = NULL;
					e = n;
					pBuff = n;
				}
				else
				{
					n->next = NULL;
					e->next = n;
					e = n;
				}
				n = (PMAPS) malloc(LEN);
			}
		}
		pTemp = pTemp->next;
	}
	free(n);
	close(handle);
	return iCount > 0 ? pBuff : NULL;
}

PMAPS BaseAddressSearch_FLOAT(float value, COUNT * gs, ADDRESS BaseAddr, PMAPS pMap)
{
	*gs = 0;
	
	PMAPS e, n;
	e = n = (PMAPS) malloc(LEN);
	PMAPS pBuff = n;
	long int c, ADDR;
	int handle;
	int iCount = 0;
	char lj[64];
	sprintf(lj, "/proc/%d/mem", iPID);
	handle = mt_open_mem();
	if (handle < 0) { free(n); return NULL; }
	lseek(handle, 0, SEEK_SET);
	float readValue = 0;
	PMAPS pTemp = pMap;
	while (pTemp != NULL)
	{
		c = (pTemp->taddr - pTemp->addr) / 4096;
		for (int j = 0; j < c; j++)
		{
			ADDR = pTemp->addr + j * 4096 + BaseAddr;
			if (mt_read_mem(handle, &readValue, sizeof(readValue), ADDR) == 0 && readValue == value)
			{
				iCount++;
				*gs += 1;
				ResCount += 1;
				n->addr = ADDR;
				// printf("addr:%lx,val:%d,buff=%d\n",n->addr,value,buff[i]);
				if (iCount == 1)
				{
					n->next = NULL;
					e = n;
					pBuff = n;
				}
				else
				{
					n->next = NULL;
					e->next = n;
					e = n;
				}
				n = (PMAPS) malloc(LEN);
			}
		}
		pTemp = pTemp->next;
	}
	free(n);
	close(handle);
	return iCount > 0 ? pBuff : NULL;
}

void RangeMemorySearch(char *from_value, char *to_value, COUNT * gs, TYPE type)	// 范围搜索
{
	if (gs == NULL) return;
	*gs = 0;
	PMAPS pHead = NULL;
	PMAPS pMap = NULL;
	switch (MemorySearchRange)
	{
	case ALL: pMap = readmaps(ALL); break;
	case B_BAD: pMap = readmaps(B_BAD); break;
	case C_ALLOC: pMap = readmaps(C_ALLOC); break;
	case C_BSS: pMap = readmaps(C_BSS); break;
	case C_DATA: pMap = readmaps(C_DATA); break;
	case C_HEAP: pMap = readmaps(C_HEAP); break;
	case JAVA_HEAP: pMap = readmaps(JAVA_HEAP); break;
	case A_ANONMYOUS: pMap = readmaps(A_ANONMYOUS); break;
	case CODE_SYSTEM: pMap = readmaps(CODE_SYSTEM); break;
	case STACK: pMap = readmaps(STACK); break;
	case ASHMEM: pMap = readmaps(ASHMEM); break;
	default:
		printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
	if (pMap == NULL)
	{
		puts("初始化错误");
		return (void)0;
	}
	switch (type)
	{
	case DWORD:
	{
		if (atoi(from_value) > atoi(to_value))
			pHead = RangeMemorySearch_DWORD(atoi(to_value), atoi(from_value), gs, pMap);
		else
			pHead = RangeMemorySearch_DWORD(atoi(from_value), atoi(to_value), gs, pMap);
		break;
	}
	case FLOAT:
	{
		if (atof(from_value) > atof(to_value))
			pHead = RangeMemorySearch_FLOAT(atof(to_value), atof(from_value), gs, pMap);
		else
			pHead = RangeMemorySearch_FLOAT(atof(from_value), atof(to_value), gs, pMap);
		break;
	}
	default:
		printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
	ClearMaps(pMap);
	if (pHead == NULL)
	{
		ClearResults();
		ResultType = type;
		return (void)0;
	}
	ClearResults();
	ResCount = *gs;
	Res = pHead;				// Res指针指向链表
	ResultType = type;
}

PMAPS RangeMemorySearch_DWORD(int from_value, int to_value, COUNT * gs, PMAPS pMap)	// DWORD
{
	
	*gs = 0;
	PMAPS pTemp = NULL;
	pTemp = pMap;
	PMAPS n, e;
	e = n = (PMAPS) malloc(LEN);
	PMAPS pBuff;
	pBuff = n;
	int handle;					// 句柄
	int iCount = 0;				// 链表长度
	int c;
	char lj[64];				// 路径
	int buff[1024] = { 0 };		// 缓冲区
	memset(buff, 0, 4);
	sprintf(lj, "/proc/%d/mem", iPID);
	handle = mt_open_mem();
	if (handle < 0) { free(n); return NULL; }
	lseek(handle, 0, SEEK_SET);
	while (pTemp != NULL)		// 读取maps里面的地��
	{
		c = (pTemp->taddr - pTemp->addr) / 4096;
		for (int j = 0; j < c; j++)
		{
			if (mt_read_mem(handle, buff, sizeof(buff), pTemp->addr + j * 4096) != 0) continue;
			for (int i = 0; i < 1024; i++)
			{
				if (buff[i] >= from_value && buff[i] <= to_value)	// 判断值是否在这两者之间
				{
					iCount++;
					*gs += 1;
					ResCount += 1;
					n->addr = (pTemp->addr) + (j * 4096) + (i * 4);
					if (iCount == 1)
					{
						n->next = NULL;
						e = n;
						pBuff = n;
					}
					else
					{
						n->next = NULL;
						e->next = n;
						e = n;
					}
					n = (PMAPS) malloc(LEN);
				}
			}
		}
		pTemp = pTemp->next;
	}
	free(n);
	close(handle);
	return iCount > 0 ? pBuff : NULL;
}

PMAPS RangeMemorySearch_FLOAT(float from_value, float to_value, COUNT * gs, PMAPS pMap)	// FLOAT
{
	
	*gs = 0;
	PMAPS pTemp = NULL;
	pTemp = pMap;
	PMAPS n, e;
	e = n = (PMAPS) malloc(LEN);
	PMAPS pBuff;
	pBuff = n;
	int handle;					// 句柄
	int iCount = 0;				// 链表长度
	int c;
	char lj[64];				// 路径
	float buff[1024] = { 0 };	// 缓冲区
	sprintf(lj, "/proc/%d/mem", iPID);
	handle = mt_open_mem();
	if (handle < 0) { free(n); return NULL; }
	lseek(handle, 0, SEEK_SET);
	while (pTemp != NULL)
	{
		c = (pTemp->taddr - pTemp->addr) / 4096;
		for (int j = 0; j < c; j += 1)
		{
			if (mt_read_mem(handle, buff, sizeof(buff), pTemp->addr + (j * 4096)) != 0) continue;
			for (int i = 0; i < 1024; i += 1)
			{
				if (buff[i] >= from_value && buff[i] <= to_value)	// 判断。。。
				{
					iCount++;
					*gs += 1;
					ResCount += 1;
					n->addr = (pTemp->addr) + (j * 4096) + (i * 4);
					if (iCount == 1)
					{
						n->next = NULL;
						e = n;
						pBuff = n;
					}
					else
					{
						n->next = NULL;
						e->next = n;
						e = n;
					}
					n = (PMAPS) malloc(LEN);
				}
				// printf("buff[%d]=%f\n",l,buff[l]);
				// usleep(1);
			}
			// memset(buff,0,4);
		}
		pTemp = pTemp->next;
	}
	free(n);
	close(handle);
	return iCount > 0 ? pBuff : NULL;
}

void MemorySearch(char *value, int *gs, TYPE type)
{
	if (gs == NULL) return;
	*gs = 0;
	PMAPS pHead = NULL;
	PMAPS pMap = NULL;
	switch (MemorySearchRange)
	{
	case ALL: pMap = readmaps(ALL); break;
	case B_BAD: pMap = readmaps(B_BAD); break;
	case C_ALLOC: pMap = readmaps(C_ALLOC); break;
	case C_BSS: pMap = readmaps(C_BSS); break;
	case C_DATA: pMap = readmaps(C_DATA); break;
	case C_HEAP: pMap = readmaps(C_HEAP); break;
	case JAVA_HEAP: pMap = readmaps(JAVA_HEAP); break;
	case A_ANONMYOUS: pMap = readmaps(A_ANONMYOUS); break;
	case CODE_SYSTEM: pMap = readmaps(CODE_SYSTEM); break;
	case STACK: pMap = readmaps(STACK); break;
	case ASHMEM: pMap = readmaps(ASHMEM); break;
	default: printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
	if (pMap == NULL)
	{
		puts("初始化错误");
		return (void)0;
	}
	switch (type)
	{
	case DWORD: pHead = MemorySearch_DWORD(atoi(value), gs, pMap); break;
	case FLOAT: pHead = MemorySearch_FLOAT(atof(value), gs, pMap); break;
	case BYTE: pHead = MemorySearch_BYTE(atoi(value), gs, pMap); break;
	default: printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
	ClearMaps(pMap);
	if (pHead == NULL)
	{
		ClearResults();
		ResultType = type;
		return (void)0;
	}
	ClearResults();
	ResCount = *gs;
	Res = pHead;				// Res指针指向链表
	ResultType = type;
}

PMAPS MemorySearch_DWORD(int value, COUNT * gs, PMAPS pMap)
{
	
	*gs = 0;
	PMAPS pTemp = NULL;
	pTemp = pMap;
	PMAPS n, e;
	e = n = (PMAPS) malloc(LEN);
	PMAPS pBuff;
	pBuff = n;
	int handle;					// 句柄
	int iCount = 0;				// 链表长度
	int c;
	char lj[64];				// 路径
	int buff[1024] = { 0 };		// 缓冲区
	memset(buff, 0, 4);
	sprintf(lj, "/proc/%d/mem", iPID);
	handle = mt_open_mem();
	if (handle < 0) { free(n); return NULL; }
	lseek(handle, 0, SEEK_SET);
	while (pTemp != NULL)		// 读取maps里面的地址
	{
		c = (pTemp->taddr - pTemp->addr) / 4096;
		for (int j = 0; j < c; j++)
		{
			if (mt_read_mem(handle, buff, sizeof(buff), pTemp->addr + j * 4096) != 0) continue;
			for (int i = 0; i < 1024; i++)
			{
				if (buff[i] == value)
				{
					iCount++;
					*gs += 1;
					ResCount += 1;
					n->addr = (pTemp->addr) + (j * 4096) + (i * 4);
					// printf("addr:%lx,val:%d,buff=%d\n",n->addr,value,buff[i]);
					if (iCount == 1)
					{
						n->next = NULL;
						e = n;
						pBuff = n;
					}
					else
					{
						n->next = NULL;
						e->next = n;
						e = n;
					}
					n = (PMAPS) malloc(LEN);
				}
			}
		}
		pTemp = pTemp->next;
	}
	free(n);
	close(handle);
	return iCount > 0 ? pBuff : NULL;
}

PMAPS MemorySearch_FLOAT(float value, COUNT * gs, PMAPS pMap)
{
	
	*gs = 0;
	PMAPS pTemp = NULL;
	pTemp = pMap;
	PMAPS n, e;
	e = n = (PMAPS) malloc(LEN);
	PMAPS pBuff;
	pBuff = n;
	int handle;					// 句柄
	int iCount = 0;				// 链表长度
	int c;
	char lj[64];				// 路径
	float buff[1024] = { 0 };	// 缓冲区
	sprintf(lj, "/proc/%d/mem", iPID);
	handle = mt_open_mem();
	if (handle < 0) { free(n); return NULL; }
	lseek(handle, 0, SEEK_SET);
	while (pTemp != NULL)
	{
		c = (pTemp->taddr - pTemp->addr) / 4096;
		for (int j = 0; j < c; j += 1)
		{
			if (mt_read_mem(handle, buff, sizeof(buff), pTemp->addr + (j * 4096)) != 0) continue;
			for (int i = 0; i < 1024; i += 1)
			{
				if (buff[i] == value)
				{
					iCount++;
					*gs += 1;
					ResCount += 1;
					n->addr = (pTemp->addr) + (j * 4096) + (i * 4);
					if (iCount == 1)
					{
						n->next = NULL;
						e = n;
						pBuff = n;
					}
					else
					{
						n->next = NULL;
						e->next = n;
						e = n;
					}
					n = (PMAPS) malloc(LEN);
				}
				// printf("buff[%d]=%f\n",l,buff[l]);
				// usleep(1);
			}
			// memset(buff,0,4);
		}
		pTemp = pTemp->next;
	}
	free(n);
	close(handle);
	return iCount > 0 ? pBuff : NULL;
}

PMAPS MemorySearch_BYTE(int value, COUNT * gs, PMAPS pMap)
{
	*gs = 0;
	PMAPS pTemp = pMap;
	PMAPS n, e;
	e = n = (PMAPS) malloc(LEN);
	PMAPS pBuff;
	pBuff = n;
	int handle;					// 句柄
	int iCount = 0;				// 链表长度
	int c;
	char lj[64];	// 路径
	unsigned char buff[4096];	// 单字节搜索必须按 4096 个字节扫描
	sprintf(lj, "/proc/%d/mem", iPID);
	handle = mt_open_mem();
	if (handle < 0) { free(n); return NULL; }
	lseek(handle, 0, SEEK_SET);
	while (pTemp != NULL)
	{
		c = (pTemp->taddr - pTemp->addr) / 4096;
		for (int j = 0; j < c; j += 1)
		{
			if (mt_read_mem(handle, buff, sizeof(buff), pTemp->addr + (j * 4096)) != 0) continue;
			for (int i = 0; i < (int)sizeof(buff); i += 1)
			{
				if ((int)buff[i] == value)
				{
					iCount++;
					*gs += 1;
					n->addr = (pTemp->addr) + (j * 4096) + i;
					if (iCount == 1) { n->next = NULL; e = n; pBuff = n; }
					else { n->next = NULL; e->next = n; e = n; }
					n = (PMAPS) malloc(LEN);
				}
			}
		}
		pTemp = pTemp->next;
	}
	free(n);
	close(handle);
	return iCount > 0 ? pBuff : NULL;
}

void MemoryOffset(char *value, OFFSET offset, COUNT * gs, TYPE type)
{
	if (gs == NULL) return;
	*gs = 0;
	PMAPS pHead = NULL;
	switch (type)
	{
	case DWORD: pHead = MemoryOffset_DWORD(atoi(value), offset, Res, gs); break;
	case FLOAT: pHead = MemoryOffset_FLOAT(atof(value), offset, Res, gs); break;
	case BYTE: pHead = MemoryOffset_BYTE(atoi(value), offset, Res, gs); break;
	default: printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
	if (pHead == NULL)
	{
		ClearResults();
		ResultType = type;
		return (void)0;
	}
	ClearResults();				// 先按旧数量释放旧结果
	Res = pHead;				// 指向新搜索到的空间
	ResCount = *gs;				// 全局个数
	ResultType = type;
}

PMAPS MemoryOffset_DWORD(int value, OFFSET offset, PMAPS pBuff, COUNT * gs)	// 搜索偏移
{
	*gs = 0;
	int handle = mt_open_mem();
	if (handle < 0) return NULL;
	PMAPS pHead = NULL, pEnd = NULL;
	for (PMAPS pTemp = pBuff; pTemp != NULL; pTemp = pTemp->next)
	{
		int jg = 0;
		if (mt_read_mem(handle, &jg, sizeof(jg), pTemp->addr + offset) != 0 || jg != value) continue;
		PMAPS node = (PMAPS)malloc(LEN);
		if (node == NULL) break;
		node->addr = pTemp->addr;
		node->next = NULL;
		if (pHead == NULL) pHead = node; else pEnd->next = node;
		pEnd = node;
		*gs += 1;
	}
	close(handle);
	return pHead;
}

PMAPS MemoryOffset_FLOAT(float value, OFFSET offset, PMAPS pBuff, COUNT * gs)	// 搜索偏移
{
	*gs = 0;
	int handle = mt_open_mem();
	if (handle < 0) return NULL;
	PMAPS pHead = NULL, pEnd = NULL;
	for (PMAPS pTemp = pBuff; pTemp != NULL; pTemp = pTemp->next)
	{
		float jg = 0;
		if (mt_read_mem(handle, &jg, sizeof(jg), pTemp->addr + offset) != 0 || jg != value) continue;
		PMAPS node = (PMAPS)malloc(LEN);
		if (node == NULL) break;
		node->addr = pTemp->addr;
		node->next = NULL;
		if (pHead == NULL) pHead = node; else pEnd->next = node;
		pEnd = node;
		*gs += 1;
	}
	close(handle);
	return pHead;
}

PMAPS MemoryOffset_BYTE(int value, OFFSET offset, PMAPS pBuff, COUNT * gs)	// 搜索偏移
{
	*gs = 0;
	int handle = mt_open_mem();
	if (handle < 0) return NULL;
	PMAPS pHead = NULL, pEnd = NULL;
	for (PMAPS pTemp = pBuff; pTemp != NULL; pTemp = pTemp->next)
	{
		unsigned char jg = 0;
		if (mt_read_mem(handle, &jg, sizeof(jg), pTemp->addr + offset) != 0 || (int)jg != value) continue;
		PMAPS node = (PMAPS)malloc(LEN);
		if (node == NULL) break;
		node->addr = pTemp->addr;
		node->next = NULL;
		if (pHead == NULL) pHead = node; else pEnd->next = node;
		pEnd = node;
		*gs += 1;
	}
	close(handle);
	return pHead;
}

void RangeMemoryOffset(char *from_value, char *to_value, OFFSET offset, COUNT * gs, TYPE type)	// 范围偏移
{
	if (gs == NULL) return;
	*gs = 0;
	PMAPS pHead = NULL;
	switch (type)
	{
	case DWORD:
	{
		if (atoi(from_value) > atoi(to_value))
			pHead = RangeMemoryOffset_DWORD(atoi(to_value), atoi(from_value), offset, Res, gs);
		else
			pHead = RangeMemoryOffset_DWORD(atoi(from_value), atoi(to_value), offset, Res, gs);
		break;
	}
	case FLOAT:
	{
		if (atof(from_value) > atof(to_value))
			pHead = RangeMemoryOffset_FLOAT(atof(to_value), atof(from_value), offset, Res, gs);
		else
			pHead = RangeMemoryOffset_FLOAT(atof(from_value), atof(to_value), offset, Res, gs);
		break;
	}
	default:
		printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
	if (pHead == NULL)
	{
		ClearResults();
		ResultType = type;
		return (void)0;
	}
	ClearResults();				// 先按旧数量释放旧结果
	Res = pHead;				// 指向新搜索到的空间
	ResCount = *gs;				// 全局个数
	ResultType = type;
}

PMAPS RangeMemoryOffset_DWORD(int from_value, int to_value, OFFSET offset, PMAPS pBuff, COUNT * gs)	// 搜索偏移DWORD
{
	*gs = 0;
	int handle = mt_open_mem();
	if (handle < 0) return NULL;
	PMAPS pHead = NULL, pEnd = NULL;
	for (PMAPS pTemp = pBuff; pTemp != NULL; pTemp = pTemp->next)
	{
		int jg = 0;
		if (mt_read_mem(handle, &jg, sizeof(jg), pTemp->addr + offset) != 0
			|| jg < from_value || jg > to_value) continue;
		PMAPS node = (PMAPS)malloc(LEN);
		if (node == NULL) break;
		node->addr = pTemp->addr;
		node->next = NULL;
		if (pHead == NULL) pHead = node; else pEnd->next = node;
		pEnd = node;
		*gs += 1;
	}
	close(handle);
	return pHead;
}

PMAPS RangeMemoryOffset_FLOAT(float from_value, float to_value, OFFSET offset, PMAPS pBuff, COUNT * gs)	// 搜索偏移FLOAT
{
	*gs = 0;
	int handle = mt_open_mem();
	if (handle < 0) return NULL;
	PMAPS pHead = NULL, pEnd = NULL;
	for (PMAPS pTemp = pBuff; pTemp != NULL; pTemp = pTemp->next)
	{
		float jg = 0;
		if (mt_read_mem(handle, &jg, sizeof(jg), pTemp->addr + offset) != 0
			|| jg < from_value || jg > to_value) continue;
		PMAPS node = (PMAPS)malloc(LEN);
		if (node == NULL) break;
		node->addr = pTemp->addr;
		node->next = NULL;
		if (pHead == NULL) pHead = node; else pEnd->next = node;
		pEnd = node;
		*gs += 1;
	}
	close(handle);
	return pHead;
}

uint32 base64_encode(const uint8 *text, uint32 text_len, uint8 *encode)
{
    uint32 i, j;
    for (i = 0, j = 0; i+3 <= text_len; i+=3)
    {
        encode[j++] = alphabet_map[text[i]>>2];                             //取出第一个字符的前6位并找出对应的结果字符
        encode[j++] = alphabet_map[((text[i]<<4)&0x30)|(text[i+1]>>4)];     //将第一个字符的后2位与第二个字符的前4位进行组合并找到对应的结果字符
        encode[j++] = alphabet_map[((text[i+1]<<2)&0x3c)|(text[i+2]>>6)];   //将第二个字符的后4位与第三个字符的前2位组合并找出对应的结果字符
        encode[j++] = alphabet_map[text[i+2]&0x3f];                         //取出第三个字符的后6位并找出结果字符
    }

    if (i < text_len)
    {
        uint32 tail = text_len - i;
        if (tail == 1)
        {
            encode[j++] = alphabet_map[text[i]>>2];
            encode[j++] = alphabet_map[(text[i]<<4)&0x30];
            encode[j++] = '=';
            encode[j++] = '=';
        }
        else //tail==2
        {
            encode[j++] = alphabet_map[text[i]>>2];
            encode[j++] = alphabet_map[((text[i]<<4)&0x30)|(text[i+1]>>4)];
            encode[j++] = alphabet_map[(text[i+1]<<2)&0x3c];
            encode[j++] = '=';
        }
    }
    return j;
}

uint32 base64_decode(const uint8 *code, uint32 code_len, uint8 *plain)
{
    assert((code_len&0x03) == 0);  //如果它的条件返回错误，则终止程序执行。4���倍数。

    uint32 i, j = 0;
    uint8 quad[4];
    for (i = 0; i < code_len; i+=4)
    {
        for (uint32 k = 0; k < 4; k++)
        {
            quad[k] = reverse_map[code[i+k]];//分组，每组四个分别依次转换为base64表内的十进制数
        }

        assert(quad[0]<64 && quad[1]<64);

        plain[j++] = (quad[0]<<2)|(quad[1]>>4); //取出第一个字符对应base64表的十进制数的前6位与第二个字符对应base64表的十进制数的前2位进行组合

        if (quad[2] >= 64)
            break;
        else if (quad[3] >= 64)
        {
            plain[j++] = (quad[1]<<4)|(quad[2]>>2); //取出第二个字符对应base64表的十进制数的后4位与第三个字符对应base64表的十进制数的前4位进行组合
            break;
        }
        else
        {
            plain[j++] = (quad[1]<<4)|(quad[2]>>2);
            plain[j++] = (quad[2]<<6)|quad[3];//取出第三个字符对应base64表的十进制数的后2位与第4个字符进行组合
        }
    }
    return j;
}

char * Base64_Dec(char* input)
{
	if (input == NULL) return NULL;
	size_t text_len = strlen(input);
	if (text_len == 0 || text_len % 4 != 0) return NULL;
	size_t padding = input[text_len - 1] == '=' ? 1 : 0;
	if (padding && input[text_len - 2] == '=') padding = 2;
	if (text_len <= padding) return NULL;
	for (size_t i = 0; i < text_len; i++)
	{
		if (i >= text_len - padding)
		{
			if (input[i] != '=') return NULL;
		}
		else if (reverse_map[(unsigned char)input[i]] >= 64)
		{
			return NULL;
		}
	}
	uint8 *text = (uint8 *)input;
	uint8 *buffer = (uint8 *)malloc(text_len / 4 * 3 + 1);
	if (buffer == NULL) return NULL;
	uint32 size = base64_decode(text, (uint32)text_len, buffer);
	char *b = (char *)malloc((size_t)size + 1);
	if (b != NULL)
	{
		memcpy(b, buffer, size);
		b[size] = '\0';
	}
	free(buffer);
	return b;
}

void MemoryWrite(char *value, OFFSET offset, TYPE type)
{
	switch (type)
	{
	case DWORD: MemoryWrite_DWORD(atoi(value), Res, offset); break;
	case FLOAT: MemoryWrite_FLOAT(atof(value), Res, offset); break;
	default: printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
}

int MemoryWrite_DWORD(int value, PMAPS pBuff, OFFSET offset)
{
	int handle = mt_open_mem();
	if (handle < 0) return -1;
	int result = 0;
	PMAPS pTemp = pBuff;
	for (int i = 0; i < ResCount && pTemp != NULL; i++, pTemp = pTemp->next)
		if (mt_write_mem(handle, &value, sizeof(value), pTemp->addr + offset) != 0) { result = -1; break; }
	close(handle);
	return result;
}

int MemoryWrite_FLOAT(float value, PMAPS pBuff, OFFSET offset)
{
	int handle = mt_open_mem();
	if (handle < 0) return -1;
	int result = 0;
	PMAPS pTemp = pBuff;
	for (int i = 0; i < ResCount && pTemp != NULL; i++, pTemp = pTemp->next)
		if (mt_write_mem(handle, &value, sizeof(value), pTemp->addr + offset) != 0) { result = -1; break; }
	close(handle);
	return result;
}

void MemoryWrite_Fr(char *value, OFFSET offset, TYPE type)
{
	switch (type)
	{	
	//ttt++;
	//	case DWORD: std::thread t[ttt](MemoryWrite_DWORD_Fr,atoi(value), Res, offset); break;
	//	case FLOAT: std::thread t[ttt](MemoryWrite_FLOAT_Fr,atoi(value), Res, offset); break;
		case DWORD: MemoryWrite_DWORD_Fr(atoi(value), Res, offset); break;
		case FLOAT: MemoryWrite_FLOAT_Fr(atof(value), Res, offset); break;
		default: printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
}

int MemoryWrite_DWORD_Fr(int value, PMAPS pBuff, OFFSET offset)
{
	if (Freeze.load() == 1) return -1;
	if (MemoryWrite_DWORD(value, pBuff, offset) != 0) return -1;
	char text[32];
	snprintf(text, sizeof(text), "%d", value);
	PMAPS pTemp = pBuff;
	for (int i = 0; i < ResCount && pTemp != NULL; i++, pTemp = pTemp->next)
		if (AddFreezeItem_DWORD((ADDRESS)(pTemp->addr + offset), text) != 0) return -1;
	return StartFreeze();
}

int MemoryWrite_FLOAT_Fr(float value, PMAPS pBuff, OFFSET offset)
{
	if (Freeze.load() == 1) return -1;
	if (MemoryWrite_FLOAT(value, pBuff, offset) != 0) return -1;
	char text[64];
	snprintf(text, sizeof(text), "%.9g", (double)value);
	PMAPS pTemp = pBuff;
	for (int i = 0; i < ResCount && pTemp != NULL; i++, pTemp = pTemp->next)
		if (AddFreezeItem_FLOAT((ADDRESS)(pTemp->addr + offset), text) != 0) return -1;
	return StartFreeze();
}

void *SearchAddress(ADDRESS addr)	// 返回一个void指针,可以自行转换类型
{
	void *buf = malloc(8);
	if (buf == NULL) return NULL;
	int handle = mt_open_mem();
	if (handle < 0) { free(buf); return NULL; }
	if (mt_read_mem(handle, buf, 8, addr) != 0) { close(handle); free(buf); return NULL; }
	close(handle);
	return buf;
}

int ReadAddress(ADDRESS addr, TYPE type)
{
	return GetAddress(addr, type);
}

int GetAddress(ADDRESS addr, TYPE type)
{
	switch (type)
	{	
		case DWORD: return GetAddress_DWORD(addr);
		case FLOAT:
		{
			float value = GetAddress_FLOAT(addr);
			int bits = 0;
			memcpy(&bits, &value, sizeof(bits));
			return bits;
		}
		case BYTE: return GetAddress_BYTE(addr);
		default: printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
	return 0;
}

int GetAddress_DWORD(ADDRESS addr)
{
	int value = 0;
	int handle = mt_open_mem();
	if (handle < 0) return 0;
	if (mt_read_mem(handle, &value, sizeof(value), addr) != 0) value = 0;
	close(handle);
	return value;
}

float GetAddress_FLOAT(ADDRESS addr)
{
	float value = 0;
	int handle = mt_open_mem();
	if (handle < 0) return 0;
	if (mt_read_mem(handle, &value, sizeof(value), addr) != 0) value = 0;
	close(handle);
	return value;
}

int GetAddress_BYTE(ADDRESS addr)
{
	unsigned char value = 0;
	int handle = mt_open_mem();
	if (handle < 0) return 0;
	if (mt_read_mem(handle, &value, sizeof(value), addr) != 0) value = 0;
	close(handle);
	return (int)value;
}

int WriteAddress(ADDRESS addr, void *value, TYPE type) //写内存
{
	if (value == NULL) return -1;
	int handle = mt_open_mem();
	if (handle < 0) return -1;
	int result = 0;
	switch (type)
	{
	case DWORD:
		if (mt_write_mem(handle, value, sizeof(int), addr) != 0) result = -1;
		break;
	case FLOAT:
		if (mt_write_mem(handle, value, sizeof(float), addr) != 0) result = -1;
		break;
	default:
		printf("\033[32;1mYou Select A NULL Type!\n"); break;
	}
	close(handle);
	return result;
}


int WriteAddress_FLOAT(ADDRESS addr, float value) //写内存
{
	int handle = mt_open_mem();
	if (handle < 0) return -1;
	int result = mt_write_mem(handle, &value, sizeof(value), addr);
	close(handle);
	return result;
}

int isapkinstalled(PACKAGENAME * bm)
{
	char LJ[128];
	sprintf(LJ, "/data/data/%s/", bm);
	DIR *dir;
	dir = opendir(LJ);
	if (dir == NULL)
	{
		return 0;
	}
	else
	{
		closedir(dir);
		return 1;
	}
}

int isapkrunning(PACKAGENAME * bm)
{
	DIR *dir = NULL;
	struct dirent *ptr = NULL;
	FILE *fp = NULL;
	char filepath[50];			// 大小随意，能装下cmdline文件的路径即可
	char filetext[128];			// 大小随意，能装下要识别的命令行文本即可
	dir = opendir("/proc/");	// 打开路径
	if (dir != NULL)
	{
		while ((ptr = readdir(dir)) != NULL)	// 循环读取路径下的每一个文件/文件夹
		{
			// 如果读取到的是"."或者".."则跳过，读取到的不是文件夹名字也跳过
			if ((strcmp(ptr->d_name, ".") == 0) || (strcmp(ptr->d_name, "..") == 0))
				continue;
			if (ptr->d_type != DT_DIR)
				continue;
			sprintf(filepath, "/proc/%s/cmdline", ptr->d_name);	// 生成要读取的文件的路径
			fp = fopen(filepath, "r");	// 打开文件
			if (NULL != fp)
			{
				fgets(filetext, sizeof(filetext), fp);	// 读取文件
				if (strcmp(filetext, bm) == 0)
				{
					fclose(fp);
					closedir(dir);
					return 1;
				}
				fclose(fp);
			}
		}
	}
	if (dir != NULL) closedir(dir);	// 关闭路径
	return 0;
}

int uninstallapk(PACKAGENAME * bm)
{
	char ml[128];
	sprintf(ml, "pm uninstall %s", bm);
	system(ml);
	return 0;
}

int installapk(char *lj)
{
	char ml[128];
	sprintf(ml, "pm install %s", lj);
	system(ml);
	return 0;
}

int killprocess(PACKAGENAME * bm)
{
	int pid = getPID(bm);
	if (pid == 0)
	{
		return -1;
	}
	char ml[32];
	sprintf(ml, "kill %d", pid);
	system(ml);					// 杀掉进程
	return 0;
}

char GetProcessState(PACKAGENAME * bm)
{
	//   D 无法中断的休眠状态（通常 IO 的进程）； R
	//   正在运行，在可中断队列中； S
	//   处于休眠状态，静止状态； T
	//   停止或被追踪，暂停执行； W
	//   进入内存交换（从内核2.6开始无效）； X
	//   死掉的进程； Z 僵尸进程不存在但暂时无法消除； W:
	//   没有足够的记忆体分页可分配WCHAN
	//   正在等待的进程资源； <: 高优先级进程 N:
	//   低优先序进程 L: 有记忆体分页���配并锁在记忆体内
	//   (即时系统或捱A I/O)，即,有些页被锁进内存 s
	//   进程的领导者（在它之下有子进程）； l
	//   多进程的（使用 CLONE_THREAD, 类似 NPTL pthreads）； +
	//   位于后台的进程组； 
	int pid = getPID(bm);		// 获取pid
	if (pid == 0)
	{
		return 0;				// 无进程
	}
	FILE *fp;
	char lj[64];
	char buff[64];
	char zt = 0;
	sprintf(lj, "/proc/%d/status", pid);
	fp = fopen(lj, "r");		// 打开status文件
	if (fp == NULL)
	{
		return 0;				// 无进程
	}
	// puts("loop");
	while (!feof(fp))
	{
		fgets(buff, sizeof(buff), fp);	// 读取
		if (strstr(buff, "State"))	// 筛选
		{
			sscanf(buff, "State: %c", &zt);	// 选取
			// printf("state:%c\n",zt);
			// sleep(1);
			// puts("emmmm");
			break;				// 跳出循环
		}
	}
	// putchar(zt);
	// puts(zt2);
	fclose(fp);
	// puts("loopopp");
	return zt;					// 返回状态
}

int rebootsystem() { return system("su -c 'reboot'"); }
int PutDate() { return system("date +%F-%T"); }

int GetDate(char *date)
{
	FILE *fp;					// 文件指针
	system("date +%F-%T > log.txt");	// 执行
	if ((fp = fopen("log.txt", "r")) == NULL)
	{
		return 0;
	}
	fscanf(fp, "%s", date);		// 读取
	remove("log.txt");			// 删除
	return 1;
}

void BypassGameSafe() { system("echo 0 > /proc/sys/fs/inotify/max_user_watches"); }
void ReGameSafe() { system("echo 8192 > /proc/sys/fs/inotify/max_user_watches"); }

int killGG()					// 杀掉GG修改器
{
	// 在/data/data/[GG修改器包名]/files/里面有一个文件夹名字是GG-****
	// 如果有这个文件夹，就获取上面所说的包名，杀掉GG修改器
	DIR *dir = NULL;
	DIR *dirGG = NULL;
	struct dirent *ptr = NULL;
	struct dirent *ptrGG = NULL;
	char filepath[256];			// 大小随意，能装下cmdline文件的路径即可
	dir = opendir("/data/data");	// 打开路径
	// puts("正在杀GG");
	int flag = 1;
	if (dir != NULL)
	{
		while (flag && (ptr = readdir(dir)) != NULL)	// 循环读取路径下的每一个文件/文件夹
		{
			// 如果读取到的是"."或者".."则跳过，读取到的不是文件夹名字也跳过
			if ((strcmp(ptr->d_name, ".") == 0) || (strcmp(ptr->d_name, "..") == 0))
				continue;
			if (ptr->d_type != DT_DIR)
				continue;
			sprintf(filepath, "/data/data/%s/files", ptr->d_name);	// 生成要读取的文件的路径
			dirGG = opendir(filepath);	// 打开文件
			if (dirGG != NULL)
			{
				while ((ptrGG = readdir(dirGG)) != NULL)
				{
					if ((strcmp(ptrGG->d_name, ".") == 0) || (strcmp(ptr->d_name, "..") == 0))
						continue;
					if (ptrGG->d_type != DT_DIR)
						continue;
					if (strstr(ptrGG->d_name, "GG"))	// 判断文件夹名字
					{
						int pid;	// pid
						pid = getPID(ptr->d_name);	// 获取GG包名
						// ptr->d_name存储文件名字(也就是软件包名)
						if (pid == 0)	// 如果pid是0，代表GG没有运行
							continue;
						else	// 如果成功获取pid
							killprocess(ptr->d_name);
					}
				}
				closedir(dirGG);
				dirGG = NULL;
			}
			/* else { puts(filepath);//调试 } */
		}
	}
	if (dir != NULL) closedir(dir);	// 关闭
	return 0;
}

int killXs()					// 杀掉Xs
{
	DIR *dir = NULL;
	struct dirent *ptr = NULL;
	char filepath[256];			// 大小随意，能装下cmdline文件的路径即可
	dir = opendir("/data/data");	// 打开路径
	FILE *fp = NULL;
	if (NULL != dir)
	{
		while ((ptr = readdir(dir)) != NULL)	// 循环读取路径下的每一个文件/文件夹
		{
			// 如果读取到的是"."或者".."则跳过，读取到的不是文件夹名字也跳过
			if ((strcmp(ptr->d_name, ".") == 0) || (strcmp(ptr->d_name, "..") == 0))
				continue;
			if (ptr->d_type != DT_DIR)
				continue;
			// /data/data/%s/lib/libxscript.so
			sprintf(filepath, "/data/data/%s/lib/libxscript.so", ptr->d_name);	// 生成要读取的文件的路径
			fp = fopen(filepath, "r");
			if (fp == NULL)
				continue;
			else				// 如果读取成功(xs正在运行)
			{
				fclose(fp);
				fp = NULL;
				killprocess(ptr->d_name);
				// 杀进程
			}
			// killprocess(ptr->d_name);
		}
	}
	if (dir != NULL) closedir(dir);	// 关闭
	return 0;
}

void *FreezeThread(void *a)
{
	(void)a;
	int buf_i;
	float buf_f;
	int handle = mt_open_mem();
	if (handle < 0)
	{
		Freeze.store(0);
		return (void *)0;
	}
	PFREEZE pTemp = Pfreeze;
	while (Freeze.load() == 1)
	{
		for (int i = 0; i < FreezeCount && pTemp != NULL; i++)
		{
			switch (pTemp->type)
			{
			case DWORD:
				buf_i = atoi(pTemp->value);
				if (mt_write_mem(handle, &buf_i, sizeof(buf_i), pTemp->addr) != 0) Freeze.store(0);
				break;
			case FLOAT:
				buf_f = atof(pTemp->value);
				if (mt_write_mem(handle, &buf_f, sizeof(buf_f), pTemp->addr) != 0) Freeze.store(0);
				break;
			default:
				break;
			}
			pTemp = pTemp->next;
			usleep(delay);
		}
		pTemp = Pfreeze;		// 重新指向头指针
	}
	close(handle);
	return NULL;
}

PMAPS GetResults()				// 获取搜索出的结果
{
	if (Res == NULL)
	{
		return NULL;
	}
	else
	{
		return Res;				// 返回头指针
	}
}

int AddFreezeItem_All(char *Value, TYPE type, OFFSET offset)
{
	if (Freeze.load() == 1) return -1;
	if (ResCount == 0 || Value == NULL) return -1;
	PMAPS pTemp = Res;
	for (int i = 0; i < ResCount && pTemp != NULL; i++, pTemp = pTemp->next)
	{
		int added = 0;
		switch (type)
		{
		case DWORD:
			added = AddFreezeItem(pTemp->addr, Value, DWORD, offset);
			break;
		case FLOAT:
			added = AddFreezeItem(pTemp->addr, Value, FLOAT, offset);
			break;
		default:
			SetTextColor(COLOR_SKY_BLUE);
			puts("You Choose a NULL type");
			break;
		}
		if (added != 0) return added;
	}
	return 0;
}

int AddFreezeItem(ADDRESS addr, char *value, TYPE type, OFFSET offset)
{
	switch (type)
	{
	case DWORD:
		return AddFreezeItem_DWORD(addr + offset, value);
	case FLOAT:
		return AddFreezeItem_FLOAT(addr + offset, value);
	default:
		SetTextColor(COLOR_SKY_BLUE);
		puts("You Choose a NULL type"); break;
	}
	return -1;
}

int AddFreezeItem_DWORD(ADDRESS addr, char *value)
{
	if (Freeze.load() == 1 || value == NULL) return -1;
	PFREEZE node = (PFREEZE)malloc(FRE);
	if (node == NULL) return -1;
	node->value = strdup(value);
	if (node->value == NULL) { free(node); return -1; }
	node->addr = addr;
	node->type = DWORD;
	node->next = NULL;
	if (Pfreeze == NULL) Pfreeze = node;
	else if (pEnd != NULL) pEnd->next = node;
	else { free(node->value); free(node); return -1; }
	pEnd = node;
	pNew = node;
	FreezeCount += 1;
	return 0;
}

int AddFreezeItem_FLOAT(ADDRESS addr, char *value)
{
	if (Freeze.load() == 1 || value == NULL) return -1;
	PFREEZE node = (PFREEZE)malloc(FRE);
	if (node == NULL) return -1;
	node->value = strdup(value);
	if (node->value == NULL) { free(node); return -1; }
	node->addr = addr;
	node->type = FLOAT;
	node->next = NULL;
	if (Pfreeze == NULL) Pfreeze = node;
	else if (pEnd != NULL) pEnd->next = node;
	else { free(node->value); free(node); return -1; }
	pEnd = node;
	pNew = node;
	FreezeCount += 1;
	return 0;
}

int RemoveFreezeItem(ADDRESS addr)
{
	StopFreeze();
	int removed = 0;
	PFREEZE *link = &Pfreeze;
	while (*link != NULL)
	{
		PFREEZE current = *link;
		if (current->addr == addr)
		{
			*link = current->next;
			free(current->value);
			free(current);
			FreezeCount -= 1;
			removed += 1;
		}
		else link = &current->next;
	}
	pEnd = Pfreeze;
	while (pEnd != NULL && pEnd->next != NULL) pEnd = pEnd->next;
	pNew = pEnd;
	return removed;
}

int RemoveFreezeItem_All()
{
	StopFreeze();
	PFREEZE current = Pfreeze;
	while (current != NULL)
	{
		PFREEZE next = current->next;
		free(current->value);
		free(current);
		current = next;
	}
	Pfreeze = pEnd = pNew = NULL;
	FreezeCount = 0;
	return 0;
}

int StartFreeze()
{
	if (Freeze.load() == 1 || FreezeStarted != 0 || iPackage == NULL) return -1;
	snprintf(Fbm, sizeof(Fbm), "%s", iPackage);
	Freeze.store(1);
	if (pthread_create(&pth, NULL, FreezeThread, NULL) != 0)
	{
		Freeze.store(0);
		return -1;
	}
	FreezeStarted = 1;
	return 0;
}

int StopFreeze()
{
	Freeze.store(0);
	if (FreezeStarted != 0)
	{
		pthread_join(pth, NULL);
		FreezeStarted = 0;
	}
	return 0;
}

int SetFreezeDelay(long int De)
{
	if (De < 0) return -1;
	delay = De;
	return 0;
}

int PrintFreezeItems()
{
	PFREEZE pTemp = Pfreeze;
	for (int i = 0; i < FreezeCount && pTemp != NULL; i++, pTemp = pTemp->next)
	{
		printf("FreezeAddr:%lx,type:%s,value:%s\n", pTemp->addr, pTemp->type == DWORD ? "DWORD" : "FLOAT", pTemp->value);
	}
	return 0;
}

void SetTar(char* pName) { SetTextColor(COLOR_SKY_BLUE); 
printf("作者:浮殇"); 
iPackage = pName; iPID = getPID(pName); 
}
