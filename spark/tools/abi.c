/* Замер ABI цели для SPARK-кода Zen Nitro: смещения и константы берутся из
   настоящих заголовков (bionic или glibc), а не угадываются. Каждая константа —
   8-байтовое число в .rodata; tools/gen-abi.sh переводит их в пакет Zen_Abi. */
#define _GNU_SOURCE
#include <signal.h>
#include <ucontext.h>
#include <stddef.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <netdb.h>
#include <sys/socket.h>
#include <sys/resource.h>
#include <sys/mman.h>
#include <netinet/in.h>
#ifdef __ANDROID__
#include <netinet/tcp.h>
#else
#include <linux/tcp.h>
#endif
#include <time.h>
#include <pthread.h>
#include <sys/uio.h>
#if defined(__aarch64__)
#define R0 offsetof(ucontext_t, uc_mcontext.regs[0])
#define RW 8
#elif defined(__x86_64__)
#define R0 offsetof(ucontext_t, uc_mcontext.gregs[REG_RAX])
#define RW 8
#elif defined(__arm__)
#define R0 offsetof(ucontext_t, uc_mcontext.arm_r0)
#define RW 4
#endif
#define K(n,v) const long long zk_##n = (long long)(v);
K(Uc_R0, R0) K(Reg_Bytes, RW)
K(Si_Syscall, offsetof(siginfo_t, si_syscall))
K(Sa_Size, sizeof(struct sigaction)) K(Sa_Flags, offsetof(struct sigaction, sa_flags))
K(Sa_Handler, offsetof(struct sigaction, sa_sigaction)) K(Sa_Mask, offsetof(struct sigaction, sa_mask))
K(Sa_Flags_Size, sizeof(((struct sigaction*)0)->sa_flags))
K(SA_SIGINFO, SA_SIGINFO) K(SA_ONSTACK, SA_ONSTACK) K(SA_RESTART, SA_RESTART)
K(SIGSYS, SIGSYS) K(SIGPIPE, SIGPIPE) K(ENOSYS, ENOSYS)
K(Rlim_Size, sizeof(struct rlimit)) K(Rlim_Field, sizeof(rlim_t)) K(RLIMIT_NOFILE, RLIMIT_NOFILE)
K(EAGAIN, EAGAIN) K(EINTR, EINTR) K(EINPROGRESS, EINPROGRESS)
K(ECONNREFUSED, ECONNREFUSED) K(ENETUNREACH, ENETUNREACH) K(EHOSTUNREACH, EHOSTUNREACH)
K(AF_INET, AF_INET) K(AF_INET6, AF_INET6) K(AF_UNSPEC, AF_UNSPEC)
K(SOCK_STREAM, SOCK_STREAM) K(SOCK_DGRAM, SOCK_DGRAM) K(SOCK_NONBLOCK, SOCK_NONBLOCK) K(SOCK_CLOEXEC, SOCK_CLOEXEC)
K(SOL_SOCKET, SOL_SOCKET) K(SO_REUSEADDR, SO_REUSEADDR) K(SO_ERROR, SO_ERROR) K(SO_KEEPALIVE, SO_KEEPALIVE)
K(SO_LINGER, SO_LINGER) K(Linger_Size, sizeof(struct linger))
K(IPPROTO_IP, IPPROTO_IP) K(IPPROTO_IPV6, IPPROTO_IPV6) K(IPPROTO_TCP, IPPROTO_TCP)
K(IP_TTL, IP_TTL) K(IPV6_UNICAST_HOPS, IPV6_UNICAST_HOPS) K(IPV6_V6ONLY, IPV6_V6ONLY)
K(TCP_NODELAY, TCP_NODELAY) K(TCP_INFO, TCP_INFO)
K(Ti_State, offsetof(struct tcp_info, tcpi_state)) K(Ti_Notsent, offsetof(struct tcp_info, tcpi_notsent_bytes))
K(Ti_Size, sizeof(struct tcp_info)) K(Ti_Retransmits, offsetof(struct tcp_info, tcpi_retransmits)) K(Ti_Probes, offsetof(struct tcp_info, tcpi_probes))
K(TCP_KEEPIDLE, TCP_KEEPIDLE) K(TCP_KEEPINTVL, TCP_KEEPINTVL) K(TCP_KEEPCNT, TCP_KEEPCNT)
K(Ti_Unacked, offsetof(struct tcp_info, tcpi_unacked))
K(TCP_MD5SIG, TCP_MD5SIG) K(Md5_Size, sizeof(struct tcp_md5sig)) K(Md5_Keylen, offsetof(struct tcp_md5sig, tcpm_keylen)) K(Md5_Key, offsetof(struct tcp_md5sig, tcpm_key))
K(MSG_OOB, MSG_OOB) K(MSG_NOSIGNAL, MSG_NOSIGNAL) K(MSG_DONTWAIT, MSG_DONTWAIT)
K(POLLIN, POLLIN) K(POLLOUT, POLLOUT) K(POLLERR, POLLERR) K(POLLHUP, POLLHUP) K(POLLNVAL, POLLNVAL)
K(O_NONBLOCK, O_NONBLOCK) K(O_CLOEXEC, O_CLOEXEC)
K(SHUT_WR, SHUT_WR) K(SHUT_RDWR, SHUT_RDWR)
K(PROT_RW, PROT_READ|PROT_WRITE) K(MAP_SHARED_ANON, MAP_SHARED|MAP_ANONYMOUS) K(SPLICE_F_GIFT, SPLICE_F_GIFT)
K(Ai_Size, sizeof(struct addrinfo)) K(Ai_Flags, offsetof(struct addrinfo, ai_flags)) K(Ai_Family, offsetof(struct addrinfo, ai_family))
K(Ai_Socktype, offsetof(struct addrinfo, ai_socktype)) K(Ai_Addrlen, offsetof(struct addrinfo, ai_addrlen))
K(Ai_Addr, offsetof(struct addrinfo, ai_addr)) K(Ai_Next, offsetof(struct addrinfo, ai_next))
K(Ai_Addrlen_Size, sizeof(((struct addrinfo*)0)->ai_addrlen))
K(AI_ADDRCONFIG, AI_ADDRCONFIG)
K(CLOCK_MONOTONIC, CLOCK_MONOTONIC) K(Ts_Size, sizeof(struct timespec)) K(Time_T_Size, sizeof(time_t))
K(Ptr_Size, sizeof(void*)) K(Long_Size, sizeof(long))
K(Iov_Size, sizeof(struct iovec))
K(Pthread_T_Size, sizeof(pthread_t))
