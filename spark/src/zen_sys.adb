--  Zen Nitro — тело прослойки к libc. Не SPARK: здесь адреса и вызовы ядра.
--  Всё, что отсюда видно щиту, описано контрактами в спецификации.
--
--  Copyright (C) 2026 Zen Nitro. GPL-3.0.

with System;                  use System;
with System.Storage_Elements; use System.Storage_Elements;
with Interfaces;              use Interfaces;
with Zen_Plat;

package body Zen_Sys with SPARK_Mode => Off is

   package K renames Zen_Abi;

   ----------------------------------------------------------------------
   --  libc
   ----------------------------------------------------------------------

   function C_Socket (D, T, P : C_Int) return C_Int
     with Import, Convention => C, External_Name => "socket";
   function C_Setsockopt (Fd, Level, Name : C_Int; Val : Address; Len : C_U32) return C_Int
     with Import, Convention => C, External_Name => "setsockopt";
   function C_Getsockopt (Fd, Level, Name : C_Int; Val : Address; Len : Address) return C_Int
     with Import, Convention => C, External_Name => "getsockopt";
   function C_Bind (Fd : C_Int; A : Address; Len : C_U32) return C_Int
     with Import, Convention => C, External_Name => "bind";
   function C_Listen (Fd, Backlog : C_Int) return C_Int
     with Import, Convention => C, External_Name => "listen";
   function C_Accept4 (Fd : C_Int; A, Len : Address; Flags : C_Int) return C_Int
     with Import, Convention => C, External_Name => "accept4";
   function C_Connect (Fd : C_Int; A : Address; Len : C_U32) return C_Int
     with Import, Convention => C, External_Name => "connect";
   function C_Getsockname (Fd : C_Int; A, Len : Address) return C_Int
     with Import, Convention => C, External_Name => "getsockname";
   function C_Getpeername (Fd : C_Int; A, Len : Address) return C_Int
     with Import, Convention => C, External_Name => "getpeername";
   function C_Recv (Fd : C_Int; B : Address; N : C_Size; Flags : C_Int) return C_Long
     with Import, Convention => C, External_Name => "recv";
   function C_Send (Fd : C_Int; B : Address; N : C_Size; Flags : C_Int) return C_Long
     with Import, Convention => C, External_Name => "send";
   function C_Recvfrom (Fd : C_Int; B : Address; N : C_Size; Flags : C_Int;
                        A, Len : Address) return C_Long
     with Import, Convention => C, External_Name => "recvfrom";
   function C_Sendto (Fd : C_Int; B : Address; N : C_Size; Flags : C_Int;
                      A : Address; Len : C_U32) return C_Long
     with Import, Convention => C, External_Name => "sendto";
   function C_Close (Fd : C_Int) return C_Int
     with Import, Convention => C, External_Name => "close";
   function C_Shutdown (Fd, How : C_Int) return C_Int
     with Import, Convention => C, External_Name => "shutdown";
   function C_Poll (P : Address; N : C_Size; T : C_Int) return C_Int
     with Import, Convention => C, External_Name => "poll";
   function C_Pipe2 (Fds : Address; Flags : C_Int) return C_Int
     with Import, Convention => C, External_Name => "pipe2";
   function C_Read (Fd : C_Int; B : Address; N : C_Size) return C_Long
     with Import, Convention => C, External_Name => "read";
   function C_Write (Fd : C_Int; B : Address; N : C_Size) return C_Long
     with Import, Convention => C, External_Name => "write";
   function C_Mmap (A : Address; Len : C_Size; Prot, Flags, Fd : C_Int; Off : C_Long)
     return Address
     with Import, Convention => C, External_Name => "mmap";
   function C_Munmap (A : Address; Len : C_Size) return C_Int
     with Import, Convention => C, External_Name => "munmap";
   function C_Vmsplice (Fd : C_Int; Iov : Address; N : C_Size; Flags : C_U32) return C_Long
     with Import, Convention => C, External_Name => "vmsplice";
   function C_Splice (Fd_In : C_Int; Off_In : Address; Fd_Out : C_Int; Off_Out : Address;
                      Len : C_Size; Flags : C_U32) return C_Long
     with Import, Convention => C, External_Name => "splice";
   function C_Clock_Gettime (Clk : C_Int; Ts : Address) return C_Int
     with Import, Convention => C, External_Name => "clock_gettime";
   function C_Nanosleep (Req, Remain : Address) return C_Int
     with Import, Convention => C, External_Name => "nanosleep";
   function C_Getaddrinfo (Node, Service, Hints, Res : Address) return C_Int
     with Import, Convention => C, External_Name => "getaddrinfo";
   procedure C_Freeaddrinfo (Res : Address)
     with Import, Convention => C, External_Name => "freeaddrinfo";
   function C_Pthread_Create (Tid, Attr, Fn, Arg : Address) return C_Int
     with Import, Convention => C, External_Name => "pthread_create";
   function C_Pthread_Detach (Tid : C_Size) return C_Int
     with Import, Convention => C, External_Name => "pthread_detach";
   function C_Errno return Address
     with Import, Convention => C, External_Name => Zen_Plat.Errno_Name;

   function Errno return C_Int is
      E : C_Int with Import, Address => C_Errno;
   begin
      return E;
   end Errno;

   ----------------------------------------------------------------------
   --  Байты в памяти (все цели — little-endian)
   ----------------------------------------------------------------------

   procedure Put_Int (B : in out Bytes; Off : Natural; V : C_Int) is
      U : constant Unsigned_32 := Unsigned_32'Mod (V);
   begin
      for I in 0 .. 3 loop
         B (Off + I) := Byte (Shift_Right (U, 8 * I) and 16#FF#);
      end loop;
   end Put_Int;

   function Get_U (B : Bytes; Off, Size : Natural) return Unsigned_64 is
      V : Unsigned_64 := 0;
   begin
      for I in reverse 0 .. Size - 1 loop
         V := Shift_Left (V, 8) or Unsigned_64 (B (Off + I));
      end loop;
      return V;
   end Get_U;

   procedure Put_U (B : in out Bytes; Off, Size : Natural; V : Unsigned_64) is
   begin
      for I in 0 .. Size - 1 loop
         B (Off + I) := Byte (Shift_Right (V, 8 * I) and 16#FF#);
      end loop;
   end Put_U;

   function Peek_Addr (P : Address; Off : Natural) return Address is
      A : Address with Import, Address => P + Storage_Offset (Off);
   begin
      return A;
   end Peek_Addr;

   function Peek_Int (P : Address; Off : Natural) return C_Int is
      V : C_Int with Import, Address => P + Storage_Offset (Off);
   begin
      return V;
   end Peek_Int;

   ----------------------------------------------------------------------
   --  sockaddr
   ----------------------------------------------------------------------

   subtype Sa_Buf is Bytes (0 .. 127);

   procedure To_Sockaddr (Ep : Endpoint; Mapped : Boolean; Sa : out Sa_Buf; Len : out C_U32) is
   begin
      Sa := (others => 0);
      if Ep.Kind = Ip4 and not Mapped then
         Sa (0) := Byte (K.AF_INET);
         Sa (2) := Byte (Ep.Port / 256);
         Sa (3) := Byte (Ep.Port mod 256);
         Sa (4 .. 7) := Ep.Addr (0 .. 3);
         Len := 16;
      else
         Sa (0) := Byte (K.AF_INET6);
         Sa (2) := Byte (Ep.Port / 256);
         Sa (3) := Byte (Ep.Port mod 256);
         if Ep.Kind = Ip4 then
            Sa (18) := 16#FF#;
            Sa (19) := 16#FF#;
            Sa (20 .. 23) := Ep.Addr (0 .. 3);
         else
            Sa (8 .. 23) := Ep.Addr;
         end if;
         Len := 28;
      end if;
   end To_Sockaddr;

   function Zero_Run (B : Bytes; First, Last : Natural) return Boolean is
   begin
      for I in First .. Last loop
         if B (I) /= 0 then
            return False;
         end if;
      end loop;
      return True;
   end Zero_Run;

   function From_Sockaddr (Sa : Sa_Buf) return Endpoint is
      Ep : Endpoint := No_Endpoint;
   begin
      if Natural (Sa (0)) = K.AF_INET then
         Ep.Kind := Ip4;
         Ep.Addr (0 .. 3) := Sa (4 .. 7);
         Ep.Port := Natural (Sa (2)) * 256 + Natural (Sa (3));
      elsif Natural (Sa (0)) = K.AF_INET6 then
         Ep.Port := Natural (Sa (2)) * 256 + Natural (Sa (3));
         if Zero_Run (Sa, 8, 17) and Sa (18) = 16#FF# and Sa (19) = 16#FF# then
            Ep.Kind := Ip4;
            Ep.Addr (0 .. 3) := Sa (20 .. 23);
         else
            Ep.Kind := Ip6;
            Ep.Addr := Sa (8 .. 23);
         end if;
      end if;
      return Ep;
   end From_Sockaddr;

   procedure Set_Int_Opt (Fd : C_Int; Level, Name : Integer; V : C_Int) is
      Val : C_Int := V;
      R   : C_Int;
   begin
      R := C_Setsockopt (Fd, C_Int (Level), C_Int (Name), Val'Address, 4);
      pragma Unreferenced (R);
   end Set_Int_Opt;

   Sock_Flags : constant C_Int := C_Int (K.SOCK_NONBLOCK + K.SOCK_CLOEXEC);
   No_Md5     : Boolean := False;   --  Pretend_No_Md5: проверка пути Android на ПК

   ----------------------------------------------------------------------
   --  TCP
   ----------------------------------------------------------------------

   procedure Tcp_Listen (Port : Natural; Fd : out C_Int) is
      Sa  : Sa_Buf;
      Len : C_U32;
      Ep  : constant Endpoint := (Ip4, (127, 0, 0, 1, others => 0), Port);
   begin
      Fd := C_Socket (K.AF_INET, C_Int (K.SOCK_STREAM) + Sock_Flags, 0);
      if Fd < 0 then
         Fd := No_Fd;
         return;
      end if;
      Set_Int_Opt (Fd, K.SOL_SOCKET, K.SO_REUSEADDR, 1);
      To_Sockaddr (Ep, False, Sa, Len);
      if C_Bind (Fd, Sa'Address, Len) /= 0 or else C_Listen (Fd, 512) /= 0 then
         Close (Fd);
      end if;
   end Tcp_Listen;

   procedure Accept_One (Lfd : C_Int; Fd : out C_Int) is
   begin
      Fd := C_Accept4 (Lfd, Null_Address, Null_Address, Sock_Flags);
      if Fd < 0 then
         Fd := No_Fd;
      else
         Set_Int_Opt (Fd, K.IPPROTO_TCP, K.TCP_NODELAY, 1);
      end if;
   end Accept_One;

   procedure Tcp_Connect (Ep : Endpoint; Fd : out C_Int; Started : out Boolean) is
      Sa  : Sa_Buf;
      Len : C_U32;
      Fam : constant C_Int := (if Ep.Kind = Ip6 then K.AF_INET6 else K.AF_INET);
   begin
      Started := False;
      Fd := C_Socket (Fam, C_Int (K.SOCK_STREAM) + Sock_Flags, 0);
      if Fd < 0 then
         Fd := No_Fd;
         return;
      end if;
      Set_Int_Opt (Fd, K.IPPROTO_TCP, K.TCP_NODELAY, 1);
      Set_Int_Opt (Fd, K.SOL_SOCKET, K.SO_KEEPALIVE, 1);
      To_Sockaddr (Ep, False, Sa, Len);
      if C_Connect (Fd, Sa'Address, Len) = 0 or else Errno = K.EINPROGRESS then
         Started := True;
      else
         Close (Fd);
      end if;
   end Tcp_Connect;

   procedure Connect_Error (Fd : C_Int; Err : out C_Int) is
      E   : C_Int := 0;
      Len : C_U32 := 4;
   begin
      if C_Getsockopt (Fd, K.SOL_SOCKET, K.SO_ERROR, E'Address, Len'Address) /= 0 then
         Err := Errno;
      else
         Err := E;
      end if;
   end Connect_Error;

   function Io_Result (R : C_Long; Max : Natural) return Integer is
   begin
      if R > 0 then
         return Integer (C_Long'Min (R, C_Long (Max)));
      elsif R = 0 then
         return 0;
      elsif Errno = K.EAGAIN or else Errno = K.EINTR then
         return Again;
      else
         return Failed;
      end if;
   end Io_Result;

   procedure Recv (Fd : C_Int; B : in out Buf; From : Buf_Len; Max : Buf_Len;
                   N : out Integer) is
   begin
      if Max = 0 then
         N := Again;
         return;
      end if;
      N := Io_Result (C_Recv (Fd, B (From)'Address, C_Size (Max), 0), Max);
   end Recv;

   procedure Send (Fd : C_Int; B : Buf; From : Buf_Len; Count : Buf_Len;
                   N : out Integer) is
   begin
      if Count = 0 then
         N := 0;
         return;
      end if;
      N := Io_Result (C_Send (Fd, B (From)'Address, C_Size (Count), K.MSG_NOSIGNAL), Count);
   end Send;

   procedure Send_Urgent (Fd : C_Int; B : Buf; From : Buf_Len; Count : Buf_Len;
                          N : out Integer) is
   begin
      N := Io_Result (C_Send (Fd, B (From)'Address, C_Size (Count),
                              K.MSG_NOSIGNAL + K.MSG_OOB), Count);
   end Send_Urgent;

   procedure Close (Fd : in out C_Int) is
      R : C_Int;
   begin
      if Fd >= 0 then
         R := C_Close (Fd);
         pragma Unreferenced (R);
      end if;
      Fd := No_Fd;
   end Close;

   procedure Shutdown_Write (Fd : C_Int) is
      R : C_Int;
   begin
      R := C_Shutdown (Fd, K.SHUT_WR);
      pragma Unreferenced (R);
   end Shutdown_Write;

   procedure Get_Ttl (Fd : C_Int; V6 : Boolean; Ttl : out Integer) is
      V   : C_Int := 0;
      Len : C_U32 := 4;
      R   : C_Int;
   begin
      if V6 then
         R := C_Getsockopt (Fd, K.IPPROTO_IPV6, K.IPV6_UNICAST_HOPS, V'Address, Len'Address);
      else
         R := C_Getsockopt (Fd, K.IPPROTO_IP, K.IP_TTL, V'Address, Len'Address);
      end if;
      Ttl := (if R = 0 and V in 1 .. 255 then Integer (V) else 64);
   end Get_Ttl;

   procedure Set_Ttl (Fd : C_Int; V6 : Boolean; Ttl : Integer) is
   begin
      if V6 then
         Set_Int_Opt (Fd, K.IPPROTO_IPV6, K.IPV6_UNICAST_HOPS, C_Int (Ttl));
      else
         Set_Int_Opt (Fd, K.IPPROTO_IP, K.IP_TTL, C_Int (Ttl));
      end if;
   end Set_Ttl;

   procedure Sleep_Us (Us : Natural) is
      Ts : Bytes (0 .. 15) := (others => 0);
      R  : C_Int;
   begin
      Put_U (Ts, 0, K.Time_T_Size, Unsigned_64 (Us / 1_000_000));
      Put_U (Ts, K.Time_T_Size, K.Long_Size, Unsigned_64 ((Us mod 1_000_000) * 1_000));
      R := C_Nanosleep (Ts'Address, Null_Address);
      pragma Unreferenced (R);
   end Sleep_Us;

   procedure Wait_Sent_Confirmed (Fd : C_Int; Sent : out Boolean) is
      Ti  : Bytes (0 .. 511) := (others => 0);
      Len : C_U32;
   begin
      Sent := False;
      for I in 1 .. 500 loop
         Len := C_U32 (K.Ti_Size);
         if C_Getsockopt (Fd, K.IPPROTO_TCP, K.TCP_INFO, Ti'Address, Len'Address) /= 0 then
            return;
         end if;
         --  1 = TCP_ESTABLISHED; старое ядро без notsent_bytes — не подтверждено.
         if Ti (K.Ti_State) /= 1 or else Natural (Len) < K.Ti_Notsent + 4 then
            return;
         end if;
         if Get_U (Ti, K.Ti_Notsent, 4) = 0 then
            Sent := True;
            return;
         end if;
         Sleep_Us (200);
      end loop;
   end Wait_Sent_Confirmed;

   procedure Wait_Sent (Fd : C_Int) is
      Sent : Boolean;
   begin
      Wait_Sent_Confirmed (Fd, Sent);
      pragma Unreferenced (Sent);
   end Wait_Sent;

   procedure Tcp_Stuck (Fd : C_Int; Stuck : out Boolean) is
      Ti  : Bytes (0 .. 511) := (others => 0);
      Len : C_U32 := C_U32 (K.Ti_Size);
   begin
      Stuck := False;
      if C_Getsockopt (Fd, K.IPPROTO_TCP, K.TCP_INFO, Ti'Address, Len'Address) /= 0
        or else Natural (Len) < K.Ti_Unacked + 4
      then
         return;
      end if;
      Stuck := Ti (K.Ti_Retransmits) >= 2 and then Get_U (Ti, K.Ti_Unacked, 4) > 0;
   end Tcp_Stuck;

   procedure Tcp_Frozen (Fd : C_Int; Frozen : out Boolean; Suspect : out Boolean) is
      Ti  : Bytes (0 .. 511) := (others => 0);
      Len : C_U32 := C_U32 (K.Ti_Size);
   begin
      Frozen := False;
      Suspect := False;
      if C_Getsockopt (Fd, K.IPPROTO_TCP, K.TCP_INFO, Ti'Address, Len'Address) /= 0
        or else Natural (Len) < K.Ti_Unacked + 4
      then
         return;
      end if;
      Frozen := (Ti (K.Ti_Retransmits) >= 3 and then Get_U (Ti, K.Ti_Unacked, 4) > 0)
                or else Ti (K.Ti_Probes) >= 2;
      Suspect := Frozen
                 or else (Ti (K.Ti_Retransmits) >= 2 and then Get_U (Ti, K.Ti_Unacked, 4) > 0)
                 or else Ti (K.Ti_Probes) >= 1;
   end Tcp_Frozen;

   procedure Keepalive_Fast (Fd : C_Int; Fast : Boolean) is
   begin
      Set_Int_Opt (Fd, K.IPPROTO_TCP, K.TCP_KEEPIDLE, (if Fast then 1 else 7_200));
      Set_Int_Opt (Fd, K.IPPROTO_TCP, K.TCP_KEEPINTVL, (if Fast then 1 else 75));
      Set_Int_Opt (Fd, K.IPPROTO_TCP, K.TCP_KEEPCNT, 9);
   end Keepalive_Fast;

   type Iovec is record
      Base : Address;
      Len  : C_Size;
   end record with Convention => C;

   procedure Send_Fake (Fd : C_Int; V6 : Boolean; Real, Decoy : Buf;
                        From : Buf_Len; Count : Buf_Len;
                        Fake_Ttl, Def_Ttl : Integer; Ok : out Boolean) is
      Map_Fail : constant Address := To_Address (Integer_Address'Last);
      Size   : constant C_Size := C_Size ((Count + 4095) / 4096 * 4096);
      P      : Address;
      Fds    : array (0 .. 1) of C_Int := (others => -1);
      Iov    : Iovec;
      R      : C_Long;
      R2     : C_Int;
      Peer   : Sa_Buf := (others => 0);
      Plen   : C_U32 := 128;
      Md5    : Bytes (0 .. 255) := (others => 0);
      Md5_On : Boolean := False;

      procedure Md5_Off is
      begin
         if Md5_On then
            Md5 (K.Md5_Keylen) := 0;
            R2 := C_Setsockopt (Fd, K.IPPROTO_TCP, K.TCP_MD5SIG, Md5'Address,
                                C_U32 (K.Md5_Size));
            Md5_On := False;
         end if;
      end Md5_Off;
   begin
      Ok := False;
      P := C_Mmap (Null_Address, Size, K.PROT_RW, K.MAP_SHARED_ANON, -1, 0);
      if P = Map_Fail or else P = Null_Address then
         return;
      end if;
      declare
         Page : Bytes (0 .. Count - 1) with Import, Address => P;
      begin
         Page := Decoy (From .. From + Count - 1);
         if C_Pipe2 (Fds'Address, K.O_CLOEXEC) = 0 then
            --  Подпись TCP-MD5 на подставе: если подстава всё же долетит до
            --  сервера (он ближе TTL), Linux-сервер выбросит сегмент с
            --  неожиданной подписью, а настоящие байты придут повтором без неё.
            if not No_Md5 and then C_Getpeername (Fd, Peer'Address, Plen'Address) = 0 then
               Md5 (0 .. 127) := Peer;
               Md5 (K.Md5_Keylen) := 5;
               Md5 (K.Md5_Key .. K.Md5_Key + 4) := (122, 101, 110, 122, 122);
               Md5_On := C_Setsockopt (Fd, K.IPPROTO_TCP, K.TCP_MD5SIG, Md5'Address,
                                       C_U32 (K.Md5_Size)) = 0;
            end if;
            Set_Ttl (Fd, V6, Fake_Ttl);
            Iov := (P, C_Size (Count));
            R := C_Vmsplice (Fds (1), Iov'Address, 1, K.SPLICE_F_GIFT);
            if R = C_Long (Count) then
               R := C_Splice (Fds (0), Null_Address, Fd, Null_Address, C_Size (Count), 0);
               if R = C_Long (Count) then
                  declare
                     Sent : Boolean;
                  begin
                     Wait_Sent_Confirmed (Fd, Sent);
                     Md5_Off;
                     --  Перезаписываем страницу реальными байтами только когда
                     --  ядро подтвердило отправку подставы (notsent_bytes = 0).
                     if Sent then
                        Page := Real (From .. From + Count - 1);
                        Ok := True;
                     end if;
                  end;
               end if;
            end if;
            Md5_Off;
            Set_Ttl (Fd, V6, Def_Ttl);
            R2 := C_Close (Fds (0));
            R2 := C_Close (Fds (1));
         end if;
      end;
      R2 := C_Munmap (P, Size);
      pragma Unreferenced (R2);
   end Send_Fake;

   ----------------------------------------------------------------------
   --  UDP
   ----------------------------------------------------------------------

   procedure Udp_Local (Fd : out C_Int; Port : out Natural) is
      Sa  : Sa_Buf;
      Len : C_U32;
      Ep  : constant Endpoint := (Ip4, (127, 0, 0, 1, others => 0), 0);
   begin
      Port := 0;
      Fd := C_Socket (K.AF_INET, C_Int (K.SOCK_DGRAM) + Sock_Flags, 0);
      if Fd < 0 then
         Fd := No_Fd;
         return;
      end if;
      To_Sockaddr (Ep, False, Sa, Len);
      if C_Bind (Fd, Sa'Address, Len) /= 0 then
         Close (Fd);
         return;
      end if;
      Len := 128;
      if C_Getsockname (Fd, Sa'Address, Len'Address) /= 0 then
         Close (Fd);
         return;
      end if;
      Port := Natural (Sa (2)) * 256 + Natural (Sa (3));
   end Udp_Local;

   procedure Udp_Out (Fd : out C_Int; V6 : out Boolean) is
   begin
      V6 := True;
      Fd := C_Socket (K.AF_INET6, C_Int (K.SOCK_DGRAM) + Sock_Flags, 0);
      if Fd >= 0 then
         Set_Int_Opt (Fd, K.IPPROTO_IPV6, K.IPV6_V6ONLY, 0);
         return;
      end if;
      V6 := False;
      Fd := C_Socket (K.AF_INET, C_Int (K.SOCK_DGRAM) + Sock_Flags, 0);
      if Fd < 0 then
         Fd := No_Fd;
      end if;
   end Udp_Out;

   procedure Recv_From (Fd : C_Int; B : in out Buf; From : Buf_Len; Max : Buf_Len;
                        N : out Integer; Peer : out Endpoint) is
      Sa  : Sa_Buf := (others => 0);
      Len : C_U32 := 128;
   begin
      Peer := No_Endpoint;
      if Max = 0 then
         N := Again;
         return;
      end if;
      N := Io_Result (C_Recvfrom (Fd, B (From)'Address, C_Size (Max), 0,
                                  Sa'Address, Len'Address), Max);
      if N > 0 then
         Peer := From_Sockaddr (Sa);
      end if;
   end Recv_From;

   procedure Send_To (Fd : C_Int; Sock_V6 : Boolean; B : Buf; From : Buf_Len;
                      Count : Buf_Len; Peer : Endpoint; N : out Integer) is
      Sa  : Sa_Buf;
      Len : C_U32;
   begin
      if Peer.Kind = No_Ip or else (Peer.Kind = Ip6 and not Sock_V6) then
         N := Failed;
         return;
      end if;
      To_Sockaddr (Peer, Sock_V6, Sa, Len);
      N := Io_Result (C_Sendto (Fd, B (From)'Address, C_Size (Count), K.MSG_NOSIGNAL,
                                Sa'Address, Len), Count);
      if N = 0 and Count > 0 then
         N := Failed;
      end if;
   end Send_To;

   ----------------------------------------------------------------------
   --  poll
   ----------------------------------------------------------------------

   procedure Poll (P : in out Pfd_Array; Count : Natural; Timeout_Ms : Integer;
                   R : out Integer) is
   begin
      R := Integer (C_Poll (P'Address, C_Size (Count), C_Int (Timeout_Ms)));
   end Poll;

   ----------------------------------------------------------------------
   --  Разрешение имён
   ----------------------------------------------------------------------

   type Req_Rec is record
      Name : Bytes (0 .. Max_Name);
      Ep   : Endpoint;
   end record;

   Reqs   : array (Req_Id) of Req_Rec;
   Pipe_R : C_Int := -1;
   Pipe_W : C_Int := -1;

   function Resolver_Thread (Arg : Address) return Address with Convention => C;

   function Resolver_Thread (Arg : Address) return Address is
      Id    : constant Req_Id := Req_Id (To_Integer (Arg) mod Max_Req);
      Hints : Bytes (0 .. 63) := (others => 0);
      Res   : Address := Null_Address;
      P     : Address;
      Sa    : Sa_Buf;
      Got4, Got6 : Endpoint := No_Endpoint;
      Rc    : C_Int;
      Idv   : C_Int := C_Int (Id);
      W     : C_Long;
   begin
      Put_Int (Hints, K.Ai_Flags, C_Int (K.AI_ADDRCONFIG));
      Put_Int (Hints, K.Ai_Family, C_Int (K.AF_UNSPEC));
      Put_Int (Hints, K.Ai_Socktype, C_Int (K.SOCK_STREAM));
      Rc := C_Getaddrinfo (Reqs (Id).Name'Address, Null_Address, Hints'Address, Res'Address);
      if Rc = 0 then
         P := Res;
         while P /= Null_Address loop
            declare
               Fam : constant C_Int := Peek_Int (P, K.Ai_Family);
               A   : constant Address := Peek_Addr (P, K.Ai_Addr);
            begin
               if A /= Null_Address then
                  declare
                     Src : Bytes (0 .. 27) with Import, Address => A;
                  begin
                     Sa := (others => 0);
                     if Fam = K.AF_INET and Got4.Kind = No_Ip then
                        Sa (0 .. 15) := Src (0 .. 15);
                        Got4 := From_Sockaddr (Sa);
                     elsif Fam = K.AF_INET6 and Got6.Kind = No_Ip then
                        Sa (0 .. 27) := Src;
                        Got6 := From_Sockaddr (Sa);
                     end if;
                  end;
               end if;
            end;
            P := Peek_Addr (P, K.Ai_Next);
         end loop;
         C_Freeaddrinfo (Res);
      end if;
      --  IPv4 впереди: у многих сетей IPv6 нет, а AAAA при этом приходит.
      Reqs (Id).Ep := (if Got4.Kind /= No_Ip then Got4 else Got6);
      W := C_Write (Pipe_W, Idv'Address, 4);
      pragma Unreferenced (W);
      return Null_Address;
   end Resolver_Thread;

   procedure Resolver_Init (Pipe_Fd : out C_Int) is
      Fds : array (0 .. 1) of C_Int := (others => -1);
   begin
      if Pipe_R < 0 then
         if C_Pipe2 (Fds'Address, K.O_CLOEXEC + K.O_NONBLOCK) = 0 then
            Pipe_R := Fds (0);
            Pipe_W := Fds (1);
         end if;
      end if;
      Pipe_Fd := Pipe_R;
   end Resolver_Init;

   procedure Resolve_Start (Id : Req_Id; B : Buf; From : Buf_Len; Len : Natural;
                            Ok : out Boolean) is
      Tid : C_Size := 0;
   begin
      Ok := False;
      if Pipe_W < 0 then
         return;
      end if;
      Reqs (Id).Name (0 .. Len - 1) := B (From .. From + Len - 1);
      Reqs (Id).Name (Len) := 0;
      Reqs (Id).Ep := No_Endpoint;
      if C_Pthread_Create (Tid'Address, Null_Address, Resolver_Thread'Address,
                           To_Address (Integer_Address (Id))) = 0
      then
         if C_Pthread_Detach (Tid) /= 0 then
            null;  --  поток всё равно завершится сам
         end if;
         Ok := True;
      end if;
   end Resolve_Start;

   procedure Resolve_Next (Pipe_Fd : C_Int; Id : out Req_Id; Got : out Boolean) is
      V : C_Int := 0;
      R : C_Long;
   begin
      Id := 0;
      Got := False;
      R := C_Read (Pipe_Fd, V'Address, 4);
      if R = 4 and then V in 0 .. Max_Req - 1 then
         Id := Req_Id (V);
         Got := True;
      end if;
   end Resolve_Next;

   procedure Resolve_Result (Id : Req_Id; Ep : out Endpoint) is
   begin
      Ep := Reqs (Id).Ep;
   end Resolve_Result;

   ----------------------------------------------------------------------
   --  Подпись TCP-MD5 и расстояние до сервера
   ----------------------------------------------------------------------

   procedure Pretend_No_Md5 is
   begin
      No_Md5 := True;
   end Pretend_No_Md5;

   procedure Md5_Supported (Ok : out Boolean) is
      Fd  : C_Int;
      Md5 : Bytes (0 .. 255) := (others => 0);
      R   : C_Int;
   begin
      Ok := False;
      if No_Md5 then
         return;
      end if;
      Fd := C_Socket (K.AF_INET, C_Int (K.SOCK_STREAM) + Sock_Flags, 0);
      if Fd < 0 then
         return;
      end if;
      --  Ключ для 127.0.0.2 — лишь бы ядро приняло вызов; сокет сразу закрываем.
      Md5 (0) := Byte (K.AF_INET mod 256);
      Md5 (1) := Byte (K.AF_INET / 256);
      Md5 (4 .. 7) := (127, 0, 0, 2);
      Md5 (K.Md5_Keylen) := 5;
      Md5 (K.Md5_Key .. K.Md5_Key + 4) := (122, 101, 110, 122, 122);
      Ok := C_Setsockopt (Fd, K.IPPROTO_TCP, K.TCP_MD5SIG, Md5'Address,
                          C_U32 (K.Md5_Size)) = 0;
      R := C_Close (Fd);
      pragma Unreferenced (R);
   end Md5_Supported;

   Hop_Size   : constant := 512;
   Hop_Flight : constant := 4;      --  замеров одновременно, не больше
   subtype Hop_Index is Natural range 0 .. Hop_Size - 1;

   --  0 — пусто, 1 — идёт замер, 2 — готово, 3 — не удалось.
   --  Поток замера пишет Hop_H, потом Hop_State; основной цикл читает в
   --  обратном порядке. Слова выровнены и атомарны.
   Hop_State : array (Hop_Index) of C_Int with Atomic_Components;
   Hop_H     : array (Hop_Index) of C_Int with Atomic_Components;
   Hop_Ep    : array (Hop_Index) of Endpoint;
   Hop_Next  : Hop_Index := 0;

   type C_Pollfd is record
      Fd      : C_Int;
      Events  : C_Short;
      Revents : C_Short;
   end record with Convention => C;

   type C_Linger is record
      On, Secs : C_Int;
   end record with Convention => C;

   --  Одна проба: дойдёт ли SYN с этим TTL за Wait_Ms. Rtt — сколько ждали.
   procedure Probe (Ep : Endpoint; Ttl : Integer; Wait_Ms : Integer;
                    Ok : out Boolean; Rtt : out Integer) is
      Fam  : constant C_Int := (if Ep.Kind = Ip6 then K.AF_INET6 else K.AF_INET);
      Fd   : C_Int;
      Sa   : Sa_Buf;
      Len  : C_U32;
      P    : C_Pollfd;
      E    : C_Int := 0;
      El   : C_U32 := 4;
      Lin  : constant C_Linger := (1, 0);
      T0, T1 : Ms;
      R    : C_Int;
   begin
      Ok := False;
      Rtt := 0;
      Fd := C_Socket (Fam, C_Int (K.SOCK_STREAM) + Sock_Flags, 0);
      if Fd < 0 then
         return;
      end if;
      Set_Ttl (Fd, Ep.Kind = Ip6, Ttl);
      To_Sockaddr (Ep, False, Sa, Len);
      Now (T0);
      if C_Connect (Fd, Sa'Address, Len) = 0 or else Errno = K.EINPROGRESS then
         P := (Fd, C_Short (K.POLLOUT), 0);
         if C_Poll (P'Address, 1, C_Int (Wait_Ms)) = 1
           and then C_Getsockopt (Fd, K.SOL_SOCKET, K.SO_ERROR, E'Address, El'Address) = 0
           and then E = 0
         then
            Ok := True;
         end if;
      end if;
      Now (T1);
      Rtt := Integer (Ms'Min (T1 - T0, 10_000));
      --  Сброс вместо FIN: серверу не держать за нами TIME_WAIT.
      if C_Setsockopt (Fd, K.SOL_SOCKET, K.SO_LINGER, Lin'Address, C_U32 (K.Linger_Size)) /= 0 then
         null;   --  не вышло — закроется обычным FIN
      end if;
      R := C_Close (Fd);
      pragma Unreferenced (R);
   end Probe;

   function Hop_Thread (Arg : Address) return Address with Convention => C;

   function Hop_Thread (Arg : Address) return Address is
      I      : constant Hop_Index := Hop_Index (To_Integer (Arg) mod Hop_Size);
      Ep     : constant Endpoint := Hop_Ep (I);
      Ok     : Boolean;
      Rtt    : Integer;
      Dummy  : Integer;
      Wait   : Integer;
      Lo, Hi : Integer;
      Mid    : Integer;
   begin
      --  Обычный TTL: доступен ли сервер вообще и сколько до него идти.
      Probe (Ep, 64, 2_000, Ok, Rtt);
      if not Ok then
         Hop_State (I) := 3;
         return Null_Address;
      end if;
      Wait := Integer'Min (2 * Rtt + 60, 900);
      Lo := 1;       --  с этим TTL не доходит (первый же маршрутизатор)
      Hi := 32;
      Probe (Ep, Hi, Wait, Ok, Dummy);
      if not Ok then
         Hop_State (I) := 3;
         return Null_Address;
      end if;
      while Hi - Lo > 1 loop
         Mid := (Lo + Hi) / 2;
         Probe (Ep, Mid, Wait, Ok, Dummy);
         if Ok then
            Hi := Mid;
         else
            Lo := Mid;
         end if;
      end loop;
      --  Потерянный SYN дал бы завышенное расстояние — а это подстава,
      --  долетевшая до сервера. Ближайший «недолёт» перепроверяем ещё раз.
      if Lo >= 2 then
         Probe (Ep, Lo, Wait, Ok, Dummy);
         if Ok then
            Hi := Lo;
         end if;
      end if;
      Hop_H (I) := C_Int (Hi);
      Hop_State (I) := 2;
      return Null_Address;
   end Hop_Thread;

   function Same_Ip (A, B : Endpoint) return Boolean is
     (A.Kind = B.Kind and then A.Addr = B.Addr);

   procedure Hops_To (Ep : Endpoint; Start : Boolean; H : out Natural) is
      Busy : Natural := 0;
      Tid  : C_Size := 0;
      Slot : Hop_Index;
      Key  : constant Endpoint := (Ep.Kind, Ep.Addr, 443);
   begin
      H := 0;
      if Ep.Kind = No_Ip then
         return;
      end if;
      for I in Hop_Index loop
         if Hop_State (I) /= 0 and then Same_Ip (Hop_Ep (I), Ep) then
            if Hop_State (I) = 2 then
               H := Natural (C_Int'Min (C_Int'Max (Hop_H (I), 0), 64));
            end if;
            return;
         end if;
         if Hop_State (I) = 1 then
            Busy := Busy + 1;
         end if;
      end loop;
      if not Start or else Busy >= Hop_Flight then
         return;
      end if;
      --  Место по кругу; идущий замер не затираем.
      for K in 1 .. Hop_Size loop
         exit when Hop_State (Hop_Next) /= 1;
         Hop_Next := (if Hop_Next = Hop_Size - 1 then 0 else Hop_Next + 1);
      end loop;
      Slot := Hop_Next;
      Hop_Next := (if Hop_Next = Hop_Size - 1 then 0 else Hop_Next + 1);
      if Hop_State (Slot) = 1 then
         return;
      end if;
      Hop_Ep (Slot) := Key;
      Hop_H (Slot) := 0;
      Hop_State (Slot) := 1;
      if C_Pthread_Create (Tid'Address, Null_Address, Hop_Thread'Address,
                           To_Address (Integer_Address (Slot))) = 0
      then
         if C_Pthread_Detach (Tid) /= 0 then
            null;
         end if;
      else
         Hop_State (Slot) := 3;
      end if;
   end Hops_To;

   ----------------------------------------------------------------------
   --  Время, журнал, случайность
   ----------------------------------------------------------------------

   procedure Now (T : out Ms) is
      Ts : Bytes (0 .. 15) := (others => 0);
      Sec, Nsec : Unsigned_64;
   begin
      if C_Clock_Gettime (K.CLOCK_MONOTONIC, Ts'Address) /= 0 then
         T := 0;
         return;
      end if;
      Sec := Get_U (Ts, 0, K.Time_T_Size);
      Nsec := Get_U (Ts, K.Time_T_Size, K.Long_Size);
      T := Ms ((Sec mod 2 ** 40) * 1000 + (Nsec mod 1_000_000_000) / 1_000_000);
   end Now;

   procedure Sleep_Ms (N : Natural) is
   begin
      Sleep_Us (Natural'Min (N, 2_000) * 1000);
   end Sleep_Ms;

   Line : Bytes (0 .. 511);

   procedure Put_Str (Pos : in out Natural; S : String) is
   begin
      for C of S loop
         exit when Pos > Line'Last;
         Line (Pos) := Byte (Character'Pos (C));
         Pos := Pos + 1;
      end loop;
   end Put_Str;

   procedure Put_Num (Pos : in out Natural; V : Integer) is
      Digits_Buf : Bytes (0 .. 11);
      N : Natural := 0;
      U : Unsigned_32;
   begin
      if V < 0 then
         Put_Str (Pos, "-");
         U := Unsigned_32 (-(Long_Long_Integer (V)));
      else
         U := Unsigned_32 (V);
      end if;
      loop
         Digits_Buf (N) := Byte (48 + U mod 10);
         N := N + 1;
         U := U / 10;
         exit when U = 0;
      end loop;
      for I in reverse 0 .. N - 1 loop
         exit when Pos > Line'Last;
         Line (Pos) := Digits_Buf (I);
         Pos := Pos + 1;
      end loop;
   end Put_Num;

   procedure Log (Msg : String) is
      Pos : Natural := 0;
   begin
      Put_Str (Pos, Msg);
      Zen_Plat.Write_Log (Line'Address, Pos);
   end Log;

   procedure Log_Num (Msg : String; V : Integer) is
      Pos : Natural := 0;
   begin
      Put_Str (Pos, Msg);
      Put_Num (Pos, V);
      Zen_Plat.Write_Log (Line'Address, Pos);
   end Log_Num;

   Hex : constant String := "0123456789abcdef";

   procedure Log_Ep (Msg : String; Ep : Endpoint; V : Integer) is
      Pos : Natural := 0;
   begin
      Put_Str (Pos, Msg);
      case Ep.Kind is
         when Ip4 =>
            for I in 0 .. 3 loop
               Put_Num (Pos, Integer (Ep.Addr (I)));
               if I < 3 then
                  Put_Str (Pos, ".");
               end if;
            end loop;
         when Ip6 =>
            Put_Str (Pos, "[");
            for I in 0 .. 7 loop
               declare
                  Hi : constant Natural := Natural (Ep.Addr (2 * I));
                  Lo : constant Natural := Natural (Ep.Addr (2 * I + 1));
               begin
                  Put_Str (Pos, Hex (Hi / 16 + 1 .. Hi / 16 + 1));
                  Put_Str (Pos, Hex (Hi mod 16 + 1 .. Hi mod 16 + 1));
                  Put_Str (Pos, Hex (Lo / 16 + 1 .. Lo / 16 + 1));
                  Put_Str (Pos, Hex (Lo mod 16 + 1 .. Lo mod 16 + 1));
               end;
               if I < 7 then
                  Put_Str (Pos, ":");
               end if;
            end loop;
            Put_Str (Pos, "]");
         when No_Ip =>
            Put_Str (Pos, "?");
      end case;
      Put_Str (Pos, ":");
      Put_Num (Pos, Ep.Port);
      Put_Str (Pos, " ");
      Put_Num (Pos, V);
      Zen_Plat.Write_Log (Line'Address, Pos);
   end Log_Ep;

   Seed : Unsigned_64 := 16#9E37_79B9_7F4A_7C15#;

   procedure Random (V : out Natural) is
      T : Ms;
   begin
      Now (T);
      Seed := Seed * 6_364_136_223_846_793_005 + 1_442_695_040_888_963_407 + Unsigned_64 (T);
      V := Natural (Shift_Right (Seed, 33) and 16#3FFF_FFFF#);
   end Random;

end Zen_Sys;
