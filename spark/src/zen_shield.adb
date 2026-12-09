--  Zen Nitro — DPI-щит (SPARK).
--  Copyright (C) 2026 Zen Nitro. GPL-3.0.

with Zen_Types; use Zen_Types;
with Zen_Wire;  use Zen_Wire;
with Zen_Sys;   use Zen_Sys;
with Zen_Abi;

package body Zen_Shield with
  SPARK_Mode,
  Refined_State => (State => (Conns, Up, Dn, Fst, Decoy, Junk, Pfds, Map_Slot, Map_Side,
                              Cache, Cache_Next, Nets, Net_Next, Req_Owner, Req_Busy, Req_Next,
                              Un_Name, Strat, Md5_Ok, Stat_Conn, Stat_Esc, Stat_Log, Stat_Frz,
                              Next_Stat))
is
   pragma Warnings
     (GNATprove, Off, "* is set by * but not used after the call",
      Reason => "итог отправки датаграммы и закрытия не нужен: UDP теряет пакеты сам, а закрытый сокет больше не используется");

   ----------------------------------------------------------------------
   --  Стратегии
   ----------------------------------------------------------------------

   No_Step : constant Step := (Plain, From_Start, 0);
   No_Steps : constant Steps := (others => (Plain, From_Start, 0));

   --  Группы нарезки. Функции, а не константы: библиотека собрана без кода
   --  предвыполнения, а агрегаты из вызовов требовали бы его.
   --
   --  None     — ничего не резать.
   --  Split    — разрез после первого байта и сразу за началом имени.
   --  Disorder — первый байт уходит с TTL=1 и теряется в пути; ядро повторит
   --             его после остальных: сервер соберёт поток, DPI — без начала.
   --  Tlsrec   — две TLS-записи с границей внутри имени + первый байт вразнобой.
   --  Urgent   — байт срочных данных (URG) после первого байта.
   --  Fake     — подставное приветствие с незапрещённым именем (*.vk.com): DPI
   --             его видит, сервер — нет (TTL на прыжок короче пути до
   --             сервера, либо подпись TCP-MD5); повтор того же участка несёт
   --             настоящие байты. Снимает «заморозку» зарубежного хостинга.
   --  Multi    — много мелких кусков вокруг имени.
   --  Max      — всё сразу: запись режется в середине имени, вразнобой, URG,
   --             подстава.
   type Group_Kind is (K_None, K_Split, K_Disorder, K_Tlsrec, K_Urgent, K_Fake,
                       K_Multi, K_Max, K_Pieces, K_Rec_Pieces, K_Fake5, K_Urgent_Sni,
                       K_Rec_Fake);

   function Make (K : Group_Kind) return Group is
     (case K is
         when K_None =>
           (0, No_Steps, False, From_Start, 0, 8),
         when K_Split =>
           (2, (1 => (Plain, From_Start, 1), 2 => (Plain, From_Sni, 1),
                others => No_Step), False, From_Start, 0, 8),
         when K_Disorder =>
           (2, (1 => (Disorder, From_Start, 1), 2 => (Plain, From_Sni, 1),
                others => No_Step), False, From_Start, 0, 8),
         when K_Tlsrec =>
           (1, (1 => (Plain, From_Start, 1), others => No_Step),
            True, From_Sni, 1, 8),
         when K_Urgent =>
           (2, (1 => (Urgent, From_Start, 1), 2 => (Plain, From_Sni, 1),
                others => No_Step), False, From_Start, 0, 8),
         when K_Fake =>
           (2, (1 => (Plain, From_Start, 1), 2 => (Fake, From_End, -1),
                others => No_Step), False, From_Start, 0, 8),
         when K_Multi =>
           (5, (1 => (Disorder, From_Start, 1), 2 => (Plain, From_Start, 2),
                3 => (Plain, From_Sni, 1), 4 => (Plain, Sni_Mid, 0),
                5 => (Plain, Sni_End, 0), others => No_Step),
            False, From_Start, 0, 8),
         when K_Max =>
           (3, (1 => (Disorder, From_Start, 1), 2 => (Urgent, From_Sni, 1),
                3 => (Fake, From_End, -1), others => No_Step),
            True, Sni_Mid, 0, 8),
         when K_Pieces =>
           (5, (1 => (Plain, From_Start, 1), 2 => (Plain, From_Start, 2),
                3 => (Plain, From_Sni, 1), 4 => (Plain, Sni_Mid, 0),
                5 => (Plain, Sni_End, 0), others => No_Step),
            False, From_Start, 0, 8),
         when K_Rec_Pieces =>
           (4, (1 => (Plain, From_Start, 1), 2 => (Plain, From_Start, 2),
                3 => (Plain, From_Sni, 1), 4 => (Plain, Sni_End, 0),
                others => No_Step), True, Sni_Mid, 0, 8),
         when K_Fake5 =>
           (2, (1 => (Plain, From_Start, 1), 2 => (Fake, From_End, -1),
                others => No_Step), False, From_Start, 0, 5),
         when K_Urgent_Sni =>
           (3, (1 => (Plain, From_Start, 1), 2 => (Urgent, From_Sni, 1),
                3 => (Plain, Sni_Mid, 0), others => No_Step), False, From_Start, 0, 8),
         when K_Rec_Fake =>
           (2, (1 => (Plain, From_Start, 1), 2 => (Fake, From_End, -1),
                others => No_Step), True, From_Sni, 1, 8));

   Max_Chain : constant := 4;
   subtype Chain_Len is Positive range 1 .. Max_Chain;
   subtype Grp_Index is Natural range 0 .. Max_Chain - 1;

   --  0 .. 5 — стратегии из настроек; 10 + номер группы — одна группа без
   --  запаса (для проверки групп по отдельности, «zen-shield порт 16»).
   Test_Base : constant := 10;
   subtype Strat_Index is Natural
     range 0 .. Test_Base + Group_Kind'Pos (Group_Kind'Last);

   function Chain_Length (St : Strat_Index) return Chain_Len is
     (case St is
         when 0 .. 5     => 4,
         when others     => 1);

   --  Цепочки подобраны на живом ТСПУ (декабрь 2026, домашний провайдер):
   --  • заблокированные по имени сайты (YouTube, rutracker) открывают Multi,
   --    RecPieces и UrgSni; обычный split и disorder одним куском ТСПУ
   --    глушит целиком;
   --  • зарубежный хостинг (Cloudflare: linkedin, x.com, discord…) ТСПУ
   --    после 10–20 КБ «морозит», если не узнал имени настоящего сайта, — тут
   --    помогает только подстава (Fake) с именем *.vk.com.
   --  Поэтому в основных стратегиях подстава стоит последней: щит замечает
   --  заморозку сам (Timers) и для этого адреса дальше начинает с неё.
   --  В «Агрессивной» и «Максимальной» подстава первая — с первого раза.
   function Chain_Kind (St : Strat_Index; I : Grp_Index) return Group_Kind is
     (case St is
         when 0 =>               --  Бронебойная (авто)
           (case I is when 0 => K_Multi,      when 1 => K_Rec_Pieces,
                      when 2 => K_Urgent_Sni, when 3 => K_Fake),
         when 1 =>               --  Классическая (OOB по имени)
           (case I is when 0 => K_Urgent_Sni, when 1 => K_Rec_Pieces,
                      when 2 => K_Multi,      when 3 => K_Fake),
         when 2 =>               --  Агрессивная (подстава + запись)
           (case I is when 0 => K_Fake,       when 1 => K_Rec_Pieces,
                      when 2 => K_Urgent_Sni, when 3 => K_Multi),
         when 3 =>               --  Мульти-сплит
           (case I is when 0 => K_Multi,      when 1 => K_Urgent_Sni,
                      when 2 => K_Rec_Pieces, when 3 => K_Fake),
         when 4 =>               --  Мягкая: сначала без нарезки
           (case I is when 0 => K_None,       when 1 => K_Multi,
                      when 2 => K_Rec_Pieces, when 3 => K_Fake),
         when 5 =>               --  Максимальная (подставной пакет)
           (case I is when 0 => K_Fake,       when 1 => K_Multi,
                      when 2 => K_Rec_Pieces, when 3 => K_Urgent_Sni),
         when Test_Base .. Strat_Index'Last =>
           Group_Kind'Val (St - Test_Base),
         when others => K_None);

   --  Номер группы-подставы в цепочке (против заморозки); Max_Chain — нет такой.
   function Anti_Freeze (St : Strat_Index) return Natural is
     (case St is
         when 0 | 1 | 3 | 4 => 3,
         when 2 | 5         => 0,
         when others        => Max_Chain);

   function Uses_Fake (K : Group_Kind) return Boolean is
     (K in K_Fake | K_Max | K_Fake5 | K_Rec_Fake);

   ----------------------------------------------------------------------
   --  Соединения
   ----------------------------------------------------------------------

   subtype Slot_Ref is Natural range 0 .. Max_Conn;

   type Phase is (Free, Greet, Request, Resolving, Connecting, Wait_First,
                  Probing, Relay, Udp_Ctl);

   type Conn is record
      Ph        : Phase;
      Cfd, Sfd  : C_Int;
      Ufd, Vfd  : C_Int;          --  UDP: к клиенту (127.0.0.1) и наружу
      V_V6      : Boolean;
      U_Peer    : Endpoint;       --  адрес UDP-сокета клиента
      Dest      : Endpoint;
      Up_Len    : Buf_Len;        --  клиент → сервер, ждёт отправки в Up
      Up_Off    : Buf_Len;
      Dn_Len    : Buf_Len;        --  сервер → клиент, ждёт отправки в Dn
      Dn_Off    : Buf_Len;
      Fst_Len   : Buf_Len;        --  первый запрос клиента для повтора
      Grp       : Grp_Index;
      Deadline  : Ms;
      Req       : Req_Id;
      Replay    : Boolean;        --  переподключение со следующей группой
      C_Eof     : Boolean;
      S_Eof     : Boolean;
      Watch     : Boolean;        --  ждём первый ответ клиента после рукопожатия
      Pending   : Boolean;        --  UDP: датаграмма ждёт имени
      Un_Len    : Natural range 0 .. Max_Name;   --  UDP: запомненное имя
      Un_Ep     : Endpoint;
      Tls       : Boolean;        --  поток начался с ClientHello
      Froze     : Boolean;        --  замечена заморозка, ждём замера и закрываем
      Dn_Total  : Natural;        --  сколько пришло от сервера (до 1 МБ)
      Last_Dn   : Ms;             --  когда сервер присылал данные в последний раз
      Fake_Ttl  : Natural range 0 .. 255;   --  TTL подставы для этого соединения
      Ka_Fast   : Boolean;        --  включены частые проверки keepalive
      Hop_Wait  : Boolean;        --  приветствие ждёт замера прыжков (один раз)
   end record;

   function Empty return Conn is
     (Ph => Free, Cfd => No_Fd, Sfd => No_Fd, Ufd => No_Fd, Vfd => No_Fd,
      V_V6 => False, U_Peer => No_Endpoint, Dest => No_Endpoint,
      Up_Len => 0, Up_Off => 0, Dn_Len => 0, Dn_Off => 0, Fst_Len => 0,
      Grp => 0, Deadline => 0, Req => 0, Replay => False,
      C_Eof => False, S_Eof => False, Watch => False, Pending => False, Un_Len => 0,
      Un_Ep => No_Endpoint, Tls => False, Froze => False, Dn_Total => 0, Last_Dn => 0,
      Fake_Ttl => 0, Ka_Fast => False, Hop_Wait => False);

   type Conn_Table is array (Slot) of Conn;
   Conns   : Conn_Table :=
     (others => (Ph => Free, Cfd => -1, Sfd => -1, Ufd => -1, Vfd => -1,
                 V_V6 => False, U_Peer => (No_Ip, (others => 0), 0),
                 Dest => (No_Ip, (others => 0), 0),
                 Up_Len => 0, Up_Off => 0, Dn_Len => 0, Dn_Off => 0, Fst_Len => 0,
                 Grp => 0, Deadline => 0, Req => 0, Replay => False,
                 C_Eof => False, S_Eof => False, Watch => False, Pending => False, Un_Len => 0,
                 Un_Ep => (No_Ip, (others => 0), 0),
                 Tls => False, Froze => False, Dn_Total => 0, Last_Dn => 0,
                 Fake_Ttl => 0, Ka_Fast => False, Hop_Wait => False));
   --  Буферы лежат в Zen_Store (.bss); здесь — их имена.
   Up      : Buf_Table  with Import, Convention => C, External_Name => "zen_store_up";
   Dn      : Buf_Table  with Import, Convention => C, External_Name => "zen_store_dn";
   Fst     : Buf_Table  with Import, Convention => C, External_Name => "zen_store_fst";
   Un_Name : Name_Table with Import, Convention => C, External_Name => "zen_store_name";
   Decoy   : Buf        with Import, Convention => C, External_Name => "zen_store_decoy";
   Junk    : Buf        with Import, Convention => C, External_Name => "zen_store_junk";

   type Side is (Side_C, Side_S, Side_U, Side_V);
   Pfds     : Pfd_Array := (others => (No_Fd, 0, 0));
   Map_Slot : array (Pfd_Index) of Slot_Ref := (others => 0);
   Map_Side : array (Pfd_Index) of Side := (others => Side_C);

   --  Запомненная удачная группа для адреса.
   Cache_Size : constant := 256;
   subtype Cache_Index is Natural range 0 .. Cache_Size - 1;
   type Cache_Ent is record
      Used : Boolean;
      Ep   : Endpoint;
      Grp  : Grp_Index;
   end record;
   Cache      : array (Cache_Index) of Cache_Ent := (others => (False, No_Endpoint, 0));
   Cache_Next : Cache_Index := 0;

   --  Сети (IPv4 /16, IPv6 /32), где поток уже замерзал. Cloudflare и другие
   --  раздают на одно имя разные адреса из одной сети: заморозка одного
   --  адреса — повод сразу начинать с подставы и для соседних.
   Net_Size : constant := 256;
   subtype Net_Index is Natural range 0 .. Net_Size - 1;
   type Net_Ent is record
      Used : Boolean;
      Kind : Ip_Kind;
      Pfx  : Bytes (0 .. 3);
   end record;
   Nets     : array (Net_Index) of Net_Ent :=
     (others => (False, No_Ip, (others => 0)));
   Net_Next : Net_Index := 0;


   Req_Owner : array (Req_Id) of Slot_Ref := (others => 0);
   Req_Busy  : array (Req_Id) of Boolean := (others => False);
   Req_Next  : Req_Id := 0;

   Strat     : Strat_Index := 0;
   Md5_Ok    : Boolean := False;   --  ядро умеет TCP-MD5 (ПК — да, Android — нет)
   Stat_Conn : Natural := 0;
   Stat_Esc  : Natural := 0;
   Stat_Log  : Natural := 0;
   Stat_Frz  : Natural := 0;
   Next_Stat : Ms := 0;

   Probe_Ms   : constant := 4_000;    --  ждём ответа на ClientHello
   Connect_Ms : constant := 10_000;
   Name_Ms    : constant := 15_000;
   Hello_Ms   : constant := 300;      --  дожидаемся приветствия целиком
   Greet_Ms   : constant := 10_000;
   Quiet_Ms   : constant := 1_500;    --  тишина сервера, после которой смотрим на заморозку
   Freeze_Ms  : constant := 1_500;    --  сколько ждём замера прыжков перед закрытием
   Hop_Ms     : constant := 1_200;    --  сколько приветствие ждёт замера прыжков
   Safe_Ttl   : constant := 6;        --  подстава без MD5 и без замера (только тестовые группы)

   function Later (T : Ms; D : Natural) return Ms is
     (if T <= 2 ** 61 and D <= 1_000_000 then T + Ms (D) else T)
     with Pre => T >= 0;

   ----------------------------------------------------------------------
   --  Вспомогательное
   ----------------------------------------------------------------------

   procedure Bump (N : in out Natural) is
   begin
      if N < Natural'Last then
         N := N + 1;
      end if;
   end Bump;

   function Same_Ep (A, B : Endpoint) return Boolean is
     (A.Kind = B.Kind and then A.Port = B.Port
      and then (for all I in Ip_Bytes'Range => A.Addr (I) = B.Addr (I)));

   procedure Cache_Find (Ep : Endpoint; Found : out Boolean; Grp : out Grp_Index) is
   begin
      for I in Cache_Index loop
         if Cache (I).Used and then Same_Ep (Cache (I).Ep, Ep) then
            Found := True;
            Grp := Cache (I).Grp;
            return;
         end if;
      end loop;
      Found := False;
      Grp := 0;
   end Cache_Find;

   --  Адреса Cloudflare (cloudflare.com/ips). Его ТСПУ «морозит» чаще всех,
   --  а на одно имя он отдаёт адреса из разных сетей: заморозка любого его
   --  адреса отмечает весь Cloudflare разом.
   function Is_Cloudflare (Ep : Endpoint) return Boolean is
      A : constant Ip_Bytes := Ep.Addr;
   begin
      if Ep.Kind = Ip4 then
         return
           (A (0) = 104 and then A (1) in 16 .. 27)
           or else (A (0) = 172 and then A (1) in 64 .. 71)
           or else (A (0) = 162 and then A (1) in 158 .. 159)
           or else (A (0) = 188 and then A (1) = 114 and then A (2) in 96 .. 111)
           or else (A (0) = 173 and then A (1) = 245 and then A (2) in 48 .. 63)
           or else (A (0) = 103 and then A (1) = 21 and then A (2) in 244 .. 247)
           or else (A (0) = 103 and then A (1) = 22 and then A (2) in 200 .. 203)
           or else (A (0) = 103 and then A (1) = 31 and then A (2) in 4 .. 7)
           or else (A (0) = 141 and then A (1) = 101 and then A (2) in 64 .. 127)
           or else (A (0) = 108 and then A (1) = 162 and then A (2) >= 192)
           or else (A (0) = 190 and then A (1) = 93 and then A (2) >= 240)
           or else (A (0) = 197 and then A (1) = 234 and then A (2) in 240 .. 243)
           or else (A (0) = 198 and then A (1) = 41 and then A (2) >= 128)
           or else (A (0) = 131 and then A (1) = 0 and then A (2) in 72 .. 75);
      elsif Ep.Kind = Ip6 then
         return
           (A (0) = 16#24# and then A (1) = 16#00# and then A (2) = 16#CB# and then A (3) = 0)
           or else (A (0) = 16#26# and then A (1) = 16#06# and then A (2) = 16#47# and then A (3) = 0)
           or else (A (0) = 16#28# and then A (1) = 16#03# and then A (2) = 16#F8# and then A (3) = 0)
           or else (A (0) = 16#24# and then A (1) = 16#05# and then A (2) = 16#B5# and then A (3) = 0)
           or else (A (0) = 16#24# and then A (1) = 16#05# and then A (2) = 16#81# and then A (3) = 0)
           or else (A (0) = 16#2A# and then A (1) = 16#06# and then A (2) = 16#98#
                    and then A (3) in 16#C0# .. 16#C7#)
           or else (A (0) = 16#2C# and then A (1) = 16#0F# and then A (2) = 16#F2#
                    and then A (3) = 16#48#);
      else
         return False;
      end if;
   end Is_Cloudflare;

   --  Ключ «весь Cloudflare» в таблице сетей (сеть 0.0/16 в интернете не встречается).
   Cf_Key : constant Bytes (0 .. 3) := (0, 0, 0, 1);

   function Same_Net (N : Net_Ent; Ep : Endpoint) return Boolean is
     (N.Used
      and then (if Is_Cloudflare (Ep) then N.Kind = Ip4 and then N.Pfx = Cf_Key
                else N.Kind = Ep.Kind
                     and then N.Pfx (0) = Ep.Addr (0) and then N.Pfx (1) = Ep.Addr (1)
                     and then (Ep.Kind = Ip4
                               or else (N.Pfx (2) = Ep.Addr (2)
                                        and then N.Pfx (3) = Ep.Addr (3)))));

   function Net_Froze (Ep : Endpoint) return Boolean is
     (for some I in Net_Index => Same_Net (Nets (I), Ep));

   procedure Net_Put (Ep : Endpoint) is
   begin
      if Ep.Kind = No_Ip or else Net_Froze (Ep) then
         return;
      end if;
      if Is_Cloudflare (Ep) then
         Nets (Net_Next) := (True, Ip4, Cf_Key);
      else
         Nets (Net_Next) := (True, Ep.Kind,
                             (Ep.Addr (0), Ep.Addr (1),
                              (if Ep.Kind = Ip6 then Ep.Addr (2) else 0),
                              (if Ep.Kind = Ip6 then Ep.Addr (3) else 0)));
      end if;
      Net_Next := (if Net_Next = Net_Size - 1 then 0 else Net_Next + 1);
   end Net_Put;

   procedure Cache_Put (Ep : Endpoint; Grp : Grp_Index) is
   begin
      for I in Cache_Index loop
         if Cache (I).Used and then Same_Ep (Cache (I).Ep, Ep) then
            Cache (I).Grp := Grp;
            return;
         end if;
      end loop;
      Cache (Cache_Next) := (True, Ep, Grp);
      Cache_Next := (if Cache_Next = Cache_Size - 1 then 0 else Cache_Next + 1);
   end Cache_Put;

   procedure Free_Slot (S : Slot) is
   begin
      if Conns (S).Ph = Resolving and then Req_Owner (Conns (S).Req) = S then
         Req_Owner (Conns (S).Req) := 0;   --  поток ещё занят, ответ выбросим
      end if;
      Close (Conns (S).Cfd);
      Close (Conns (S).Sfd);
      Close (Conns (S).Ufd);
      Close (Conns (S).Vfd);
      Conns (S) := Empty;
   end Free_Slot;

   --  Сдвинуть начало Up на Used байт (запрос SOCKS разобран).
   procedure Drop_Up (S : Slot; Used : Natural) is
      L : constant Buf_Len := Conns (S).Up_Len;
   begin
      if Used >= L then
         Conns (S).Up_Len := 0;
      else
         for I in 0 .. L - Used - 1 loop
            Up (S) (I) := Up (S) (I + Used);
         end loop;
         Conns (S).Up_Len := L - Used;
      end if;
      Conns (S).Up_Off := 0;
   end Drop_Up;

   --  Положить ответ клиенту в очередь Dn (короткие ответы SOCKS).
   procedure Queue_Dn (S : Slot; Data : Bytes) with
     Pre => Data'First = 0 and then Data'Last < 32
            and then Conns (S).Dn_Len <= Buf_Cap - 32
   is
      L : constant Buf_Len := Conns (S).Dn_Len;
   begin
      for I in Data'Range loop
         pragma Loop_Invariant (Conns (S).Dn_Len = L);
         Dn (S) (L + I) := Data (I);
      end loop;
      Conns (S).Dn_Len := L + Data'Length;
   end Queue_Dn;

   procedure Flush_Dn (S : Slot; Dead : out Boolean) is
      Fd  : constant C_Int := Conns (S).Cfd;
      Off : constant Buf_Len := Conns (S).Dn_Off;
      L   : constant Buf_Len := Conns (S).Dn_Len;
      N   : Integer;
   begin
      Dead := False;
      if L = 0 or else Off >= L then
         Conns (S).Dn_Len := 0;
         Conns (S).Dn_Off := 0;
         return;
      end if;
      Send (Fd, Dn (S), Off, L - Off, N);
      if N = Failed or else N = 0 then
         Dead := True;
         return;
      end if;
      if N > 0 then
         if Off + N >= L then
            Conns (S).Dn_Len := 0;
            Conns (S).Dn_Off := 0;
            if Conns (S).S_Eof and Conns (S).Ph = Relay then
               Shutdown_Write (Fd);
            end if;
         else
            Conns (S).Dn_Off := Off + N;
         end if;
      end if;
   end Flush_Dn;

   procedure Flush_Up (S : Slot; Dead : out Boolean) is
      Fd  : constant C_Int := Conns (S).Sfd;
      Off : constant Buf_Len := Conns (S).Up_Off;
      L   : constant Buf_Len := Conns (S).Up_Len;
      N   : Integer;
   begin
      Dead := False;
      if L = 0 or else Off >= L then
         Conns (S).Up_Len := 0;
         Conns (S).Up_Off := 0;
         return;
      end if;
      Send (Fd, Up (S), Off, L - Off, N);
      if N = Failed or else N = 0 then
         Dead := True;
         return;
      end if;
      if N > 0 then
         if Off + N >= L then
            Conns (S).Up_Len := 0;
            Conns (S).Up_Off := 0;
            if Conns (S).C_Eof then
               Shutdown_Write (Fd);
            end if;
         else
            Conns (S).Up_Off := Off + N;
         end if;
      end if;
   end Flush_Up;

   --  Отправить кусок целиком (части нарезки должны уйти отдельными
   --  сегментами и сразу; ждём недолго, если буфер сокета занят).
   procedure Send_All (Fd : C_Int; B : Buf; From : Buf_Len; Count : Buf_Len;
                       Ok : out Boolean)
     with Pre => From + Count <= Buf_Cap
   is
      Done : Natural := 0;
      N    : Integer;
   begin
      Ok := False;
      for Try in 1 .. 200 loop
         pragma Loop_Invariant (Done <= Count);
         if Done = Count then
            Ok := True;
            return;
         end if;
         Send (Fd, B, From + Done, Count - Done, N);
         if N = Failed or else N = 0 then
            return;
         elsif N > 0 then
            Done := Done + N;
         else
            Sleep_Ms (5);
         end if;
      end loop;
      Ok := Done = Count;
   end Send_All;

   ----------------------------------------------------------------------
   --  Нарезка первого пакета
   ----------------------------------------------------------------------

   procedure Desync (S : Slot; Ok : out Boolean) is
      Gr        : constant Group := Make (Chain_Kind (Strat, Conns (S).Grp));
      Fd        : constant C_Int := Conns (S).Sfd;
      V6        : constant Boolean := Conns (S).Dest.Kind = Ip6;
      L         : Buf_Len := Conns (S).Up_Len;
      Found     : Boolean;
      Sni_Off   : Natural;
      Sni_Len   : Natural;
      C         : Cuts;
      N         : Step_Count;
      Prev      : Natural := 0;
      Def_Ttl   : Integer;
      Part_Ok   : Boolean;
      Seed      : Natural;
   begin
      Ok := True;
      Find_Sni (Up (S), L, Found, Sni_Off, Sni_Len);
      if Gr.Rec_Split and then Found then
         declare
            P     : constant Integer :=
              Position (Gr.Rec_Base, Gr.Rec_Dx, L, Found, Sni_Off, Sni_Len);
            Split : Boolean;
         begin
            if P > 5 then
               Split_Record (Up (S), L, P, Split);
               if Split then
                  if Sni_Off >= P then
                     Sni_Off := Sni_Off + 5;
                  elsif P < Sni_Off + Sni_Len then
                     Sni_Len := Sni_Len + 5;
                  end if;
                  if Sni_Off > L or else Sni_Len > L - Sni_Off then
                     Found := False;
                     Sni_Off := 0;
                     Sni_Len := 0;
                  end if;
               end if;
            end if;
         end;
      end if;
      Conns (S).Up_Len := L;
      Plan (Gr, L, Found, Sni_Off, Sni_Len, C, N);
      Get_Ttl (Fd, V6, Def_Ttl);
      for I in 1 .. N loop
         pragma Loop_Invariant
           (Prev < L and then (if I = 1 then Prev = 0 else Prev = C (I - 1).Pos)
            and then Conns (S).Up_Len = L);
         declare
            P : constant Natural := C (I).Pos;
         begin
            pragma Assert (P > Prev and P < L);
            case C (I).Mode is
               when Plain =>
                  Send_All (Fd, Up (S), Prev, P - Prev, Part_Ok);
                  Wait_Sent (Fd);
               when Disorder =>
                  Set_Ttl (Fd, V6, 1);
                  Send_All (Fd, Up (S), Prev, P - Prev, Part_Ok);
                  Wait_Sent (Fd);
                  Set_Ttl (Fd, V6, Def_Ttl);
               when Urgent =>
                  declare
                     Keep : constant Byte := Up (S) (P);
                     Sent : Integer;
                  begin
                     Up (S) (P) := 97;   --  'a' — получатель его не увидит
                     Send_Urgent (Fd, Up (S), Prev, P - Prev + 1, Sent);
                     Up (S) (P) := Keep;
                     Part_Ok := Sent = P - Prev + 1;
                     Wait_Sent (Fd);
                  end;
               when Fake =>
                  Random (Seed);
                  Make_Decoy (Up (S), Found, Sni_Off, Sni_Len, Seed, Decoy);
                  Send_Fake (Fd, V6, Up (S), Decoy, Prev, P - Prev,
                             (if Conns (S).Fake_Ttl >= 1 then Conns (S).Fake_Ttl
                              else Gr.Fake_Ttl),
                             Def_Ttl, Part_Ok);
            end case;
            if not Part_Ok then
               Ok := False;
               return;
            end if;
            Prev := P;
         end;
      end loop;
      --  Хвост уходит обычным порядком (может остаться в очереди).
      Conns (S).Up_Off := Prev;
   end Desync;

   ----------------------------------------------------------------------
   --  Этапы соединения
   ----------------------------------------------------------------------

   Ok_Reply : constant Bytes (0 .. 9) := (5, 0, 0, 1, 0, 0, 0, 0, 0, 0);

   --  Коды ответа SOCKS5 (RFC 1928) для неудачи.
   Rep_Net     : constant Byte := 3;   --  сеть недоступна
   Rep_Host    : constant Byte := 4;   --  узел недоступен
   Rep_Refused : constant Byte := 5;   --  в соединении отказано

   --  До цели не дошли, а клиент ответа на запрос ещё не получил: говорим
   --  причину кодом, а не молча закрываем. Иначе ядро видит голый EOF и не
   --  отличает «нет пути» (нет IPv6, имя не разрешилось) от сбоя щита. При
   --  повторе приветствия (Replay) клиенту уже ответили «успех» — тогда
   --  остаётся только закрыть.
   procedure Fail_Socks (S : Slot; Rep : Byte) is
      Dead  : Boolean;
      Reply : constant Bytes (0 .. 9) := (5, Rep, 0, 1, 0, 0, 0, 0, 0, 0);
   begin
      if not Conns (S).Replay and then Conns (S).Dn_Len <= Buf_Cap - 32 then
         Queue_Dn (S, Reply);
         Flush_Dn (S, Dead);
         if Dead and then Stat_Log < 400 then
            Bump (Stat_Log);
            Log ("приложение ушло, не дождавшись ответа об ошибке");
         end if;
      end if;
      Free_Slot (S);
   end Fail_Socks;

   procedure Start_Connect (S : Slot; T : Ms) with Pre => T >= 0 is
      Fd      : C_Int;
      Started : Boolean;
   begin
      Tcp_Connect (Conns (S).Dest, Fd, Started);
      if not Started then
         if Stat_Log < 400 then
            Bump (Stat_Log);
            Log_Ep ("нет соединения с ", Conns (S).Dest, Conns (S).Grp);
         end if;
         Fail_Socks (S, (if Conns (S).Dest.Kind = Ip6 then Rep_Net else Rep_Host));
         return;
      end if;
      Conns (S).Sfd := Fd;
      Conns (S).Ph := Connecting;
      Conns (S).Deadline := Later (T, Connect_Ms);
   end Start_Connect;

   --  Сервер не принял приветствие: следующая группа, новое соединение.
   procedure Escalate (S : Slot; T : Ms; Why : String) with Pre => T >= 0 is
      Len : constant Chain_Len := Chain_Length (Strat);
   begin
      if Conns (S).Grp + 1 >= Len or else Conns (S).Fst_Len = 0 then
         --  Группы кончились: в следующий раз начнём сначала.
         if Stat_Log < 400 then
            Bump (Stat_Log);
            Log_Ep ("группы кончились, адрес не открылся: ", Conns (S).Dest, Conns (S).Grp);
         end if;
         Cache_Put (Conns (S).Dest, 0);
         Free_Slot (S);
         return;
      end if;
      Close (Conns (S).Sfd);
      Conns (S).Grp := Conns (S).Grp + 1;
      Cache_Put (Conns (S).Dest, Conns (S).Grp);
      Bump (Stat_Esc);
      if Stat_Log < 400 then
         Bump (Stat_Log);
         Log_Ep (Why, Conns (S).Dest, Conns (S).Grp);
      end if;
      Conns (S).Replay := True;
      Conns (S).S_Eof := False;
      Conns (S).Dn_Len := 0;
      Conns (S).Dn_Off := 0;
      Start_Connect (S, T);
   end Escalate;

   --  TTL подставы для соединения. Расстояние до сервера известно — подстава
   --  идёт на прыжок короче: все DPI по пути её видят, сервер — нет. Не
   --  известно, но ядро умеет TCP-MD5 (ПК) — TTL группы и подпись: сервер
   --  выбросит подставу, даже если она до него долетит. Ни того ни другого
   --  (Android, адрес новый) — замер запускается, и приветствие один раз
   --  ждёт его (Wait = True, до Hop_Ms); не дождалось — группу с подставой
   --  пропускаем, а последней в цепочке остаётся осторожный TTL.
   procedure Prepare_Fake (S : Slot; Wait : out Boolean) is
      Len : constant Chain_Len := Chain_Length (Strat);
      H   : Natural;
   begin
      Wait := False;
      Conns (S).Fake_Ttl := 0;
      for Try in 1 .. Max_Chain loop
         exit when not Uses_Fake (Chain_Kind (Strat, Conns (S).Grp));
         Hops_To (Conns (S).Dest, not Md5_Ok, H);
         if H >= 3 then
            Conns (S).Fake_Ttl := H - 1;
            if Stat_Log < 400 then
               Bump (Stat_Log);
               Log_Ep ("подстава на прыжок короче сервера, TTL ", Conns (S).Dest, H - 1);
            end if;
            return;
         elsif Md5_Ok then
            Conns (S).Fake_Ttl := Make (Chain_Kind (Strat, Conns (S).Grp)).Fake_Ttl;
            return;
         elsif not Conns (S).Hop_Wait then
            Conns (S).Hop_Wait := True;
            Wait := True;
            return;
         elsif Conns (S).Grp + 1 < Len then
            Conns (S).Grp := Conns (S).Grp + 1;
         else
            Conns (S).Fake_Ttl := Safe_Ttl;
            return;
         end if;
      end loop;
   end Prepare_Fake;

   --  Первые данные клиента: TLS — режем и ждём вердикта сервера.
   procedure Start_Data (S : Slot; T : Ms) with Pre => T >= 0 is
      Dead  : Boolean;
      Ok    : Boolean;
      Found : Boolean;
      Wait  : Boolean;
      Af    : constant Natural := Anti_Freeze (Strat);
      Len  : constant Chain_Len := Chain_Length (Strat);
   begin
      if Conns (S).Up_Len > 0 and then Is_Client_Hello (Up (S), Conns (S).Up_Len) then
         if not Conns (S).Replay then
            Cache_Find (Conns (S).Dest, Found, Conns (S).Grp);
            if not Found and then Af < Len and then Net_Froze (Conns (S).Dest) then
               Conns (S).Grp := Af;    --  соседний адрес этой сети уже замерзал
            end if;
            if Conns (S).Grp >= Len then
               Conns (S).Grp := 0;
            end if;
            if Len > 1 then
               Fst (S) := Up (S);
               Conns (S).Fst_Len := Conns (S).Up_Len;
            end if;
         end if;
         Conns (S).Tls := True;
         Conns (S).Last_Dn := T;
         Prepare_Fake (S, Wait);
         if Wait then
            --  Ждём замера прыжков (Timers продолжит, как только он готов).
            Conns (S).Deadline := Later (T, Hop_Ms);
            return;
         end if;
         Desync (S, Ok);
         if Ok then
            Flush_Up (S, Dead);
         else
            Dead := True;
         end if;
         if Dead then
            --  Сервер оборвал соединение прямо во время нарезки (так бывает,
            --  когда подстава долетела до него) — следующая группа.
            Escalate (S, T, "обрыв во время нарезки, следующая группа: ");
            return;
         end if;
         Conns (S).Watch := True;
         if Conns (S).Grp + 1 < Len or else Strat >= Test_Base then
            Conns (S).Ph := Probing;
            Conns (S).Deadline := Later (T, Probe_Ms);
         else
            Conns (S).Ph := Relay;
         end if;
      else
         Conns (S).Ph := Relay;
         Flush_Up (S, Dead);
         if Dead then
            Free_Slot (S);
         end if;
      end if;
   end Start_Data;

   procedure On_Connected (S : Slot; T : Ms) with Pre => T >= 0 is
      Err  : C_Int;
      Dead : Boolean;
   begin
      Connect_Error (Conns (S).Sfd, Err);
      if Err /= 0 then
         if Stat_Log < 400 then
            Bump (Stat_Log);
            Log_Ep ("сервер не принял соединение ", Conns (S).Dest, Integer (Err));
         end if;
         Fail_Socks (S, (if Err = Zen_Abi.ECONNREFUSED then Rep_Refused
                         elsif Err = Zen_Abi.ENETUNREACH then Rep_Net
                         else Rep_Host));
         return;
      end if;
      if Conns (S).Replay then
         Up (S) := Fst (S);
         Conns (S).Up_Len := Conns (S).Fst_Len;
         Conns (S).Up_Off := 0;
         Conns (S).Ph := Wait_First;
         Conns (S).Deadline := 0;
         Start_Data (S, T);
         return;
      end if;
      if Conns (S).Dn_Len <= Buf_Cap - 32 then
         Queue_Dn (S, Ok_Reply);
      end if;
      Flush_Dn (S, Dead);
      if Dead then
         Free_Slot (S);
         return;
      end if;
      Conns (S).Ph := Wait_First;
      Conns (S).Deadline := 0;
      if Conns (S).Up_Len > 0 then
         Start_Data (S, T);
      end if;
   end On_Connected;

   procedure Start_Udp (S : Slot) is
      Ufd, Vfd : C_Int;
      Port     : Natural;
      V6       : Boolean;
      Dead     : Boolean;
   begin
      Udp_Local (Ufd, Port);
      Udp_Out (Vfd, V6);
      Conns (S).Ufd := Ufd;
      Conns (S).Vfd := Vfd;
      Conns (S).V_V6 := V6;
      if Ufd < 0 or else Vfd < 0 then
         Free_Slot (S);
         return;
      end if;
      Conns (S).Up_Len := 0;
      Conns (S).Up_Off := 0;
      if Conns (S).Dn_Len <= Buf_Cap - 32 then
         Queue_Dn (S, (5, 0, 0, 1, 127, 0, 0, 1, Byte (Port / 256), Byte (Port mod 256)));
      end if;
      Flush_Dn (S, Dead);
      if Dead then
         Free_Slot (S);
         return;
      end if;
      Conns (S).Ph := Udp_Ctl;
   end Start_Udp;

   --  Разобрать то, что клиент прислал до соединения (приветствие, запрос).
   procedure Parse_Client (S : Slot; T : Ms) with Pre => T >= 0 is
      St       : Parse_Status;
      Used     : Natural;
      Cmd      : Natural;
      Ep       : Endpoint;
      Name_Off : Natural;
      Name_Len : Natural;
      Dead     : Boolean;
      Ok       : Boolean;
   begin
      if Conns (S).Ph = Greet then
         Parse_Greeting (Up (S), Conns (S).Up_Len, St, Used);
         case St is
            when Need_More =>
               return;
            when Bad =>
               Free_Slot (S);
               return;
            when Done =>
               Drop_Up (S, Used);
               if Conns (S).Dn_Len <= Buf_Cap - 32 then
                  Queue_Dn (S, (5, 0));
               end if;
               Flush_Dn (S, Dead);
               if Dead then
                  Free_Slot (S);
                  return;
               end if;
               Conns (S).Ph := Request;
         end case;
      end if;
      if Conns (S).Ph /= Request then
         return;
      end if;
      Parse_Request (Up (S), 0, Conns (S).Up_Len, St, Cmd, Ep, Name_Off, Name_Len, Used);
      case St is
         when Need_More =>
            return;
         when Bad =>
            Free_Slot (S);
            return;
         when Done =>
            null;
      end case;
      if Cmd = Cmd_Udp_Assoc then
         Start_Udp (S);
         return;
      elsif Cmd /= Cmd_Connect then
         Free_Slot (S);
         return;
      end if;
      Conns (S).Dest := Ep;
      Bump (Stat_Conn);
      if Name_Len = 0 then
         Drop_Up (S, Used);
         Start_Connect (S, T);
         return;
      end if;
      --  Имя: отдать потоку разрешения.
      if Req_Busy (Req_Next) then
         Free_Slot (S);
         return;
      end if;
      Resolve_Start (Req_Next, Up (S), Name_Off, Name_Len, Ok);
      if not Ok then
         Free_Slot (S);
         return;
      end if;
      Req_Busy (Req_Next) := True;
      Req_Owner (Req_Next) := S;
      Conns (S).Req := Req_Next;
      Req_Next := (if Req_Next = Max_Req - 1 then 0 else Req_Next + 1);
      Drop_Up (S, Used);
      Conns (S).Ph := Resolving;
      Conns (S).Deadline := Later (T, Name_Ms);
   end Parse_Client;

   ----------------------------------------------------------------------
   --  События сокетов
   ----------------------------------------------------------------------

   procedure Client_Readable (S : Slot; T : Ms) with Pre => T >= 0 is
      N    : Integer;
      L    : constant Buf_Len := Conns (S).Up_Len;
      Dead : Boolean;
   begin
      case Conns (S).Ph is
         when Greet | Request | Wait_First =>
            if L >= Data_Max then
               Free_Slot (S);
               return;
            end if;
            Recv (Conns (S).Cfd, Up (S), L, Data_Max - L, N);
            if N = Again then
               return;
            elsif N <= 0 then
               Free_Slot (S);
               return;
            end if;
            Conns (S).Up_Len := L + N;
            if Conns (S).Ph = Wait_First then
               --  Приветствие пришло не целиком — подождём остаток.
               if Is_Client_Hello (Up (S), Conns (S).Up_Len)
                 and then Record_Size (Up (S), Conns (S).Up_Len) > Conns (S).Up_Len
                 and then Conns (S).Up_Len < Data_Max
               then
                  if Conns (S).Deadline = 0 then
                     Conns (S).Deadline := Later (T, Hello_Ms);
                  end if;
                  return;
               end if;
               Start_Data (S, T);
            else
               Parse_Client (S, T);
            end if;
         when Relay =>
            if L > 0 or else Conns (S).C_Eof then
               return;
            end if;
            Recv (Conns (S).Cfd, Up (S), 0, Data_Max, N);
            if N = Again then
               return;
            elsif N = 0 then
               Conns (S).C_Eof := True;
               Shutdown_Write (Conns (S).Sfd);
               return;
            elsif N < 0 then
               Free_Slot (S);
               return;
            end if;
            --  Первое, что клиент шлёт после ответа сервера, — тревога TLS
            --  (0x15): рукопожатие не сошлось. Так бывает, когда подстава
            --  долетела до сервера. Соединение уже не спасти, но следующее к
            --  этому адресу пойдёт со следующей группой.
            if Conns (S).Watch then
               Conns (S).Watch := False;
               if (Up (S) (0) = 16#15#
                   or else (N >= 7 and then Up (S) (0) = 16#14# and then Up (S) (6) = 16#15#))
                 and then Conns (S).Grp + 1 < Chain_Length (Strat)
               then
                  Cache_Put (Conns (S).Dest, Conns (S).Grp + 1);
                  Bump (Stat_Esc);
                  if Stat_Log < 400 then
                     Bump (Stat_Log);
                     Log_Ep ("клиент отверг рукопожатие, дальше группа: ",
                             Conns (S).Dest, Conns (S).Grp + 1);
                  end if;
               end if;
            end if;
            Conns (S).Up_Len := N;
            Conns (S).Up_Off := 0;
            Flush_Up (S, Dead);
            if Dead then
               Free_Slot (S);
            end if;
         when Udp_Ctl =>
            Recv (Conns (S).Cfd, Junk, 0, Data_Max, N);
            if N = 0 or else N = Failed then
               Free_Slot (S);
            end if;
         when others =>
            --  В этих состояниях клиента не читаем; сюда приходят только
            --  ошибки и разрыв — значит, клиент ушёл.
            Free_Slot (S);
      end case;
   end Client_Readable;

   procedure Server_Readable (S : Slot; T : Ms) with Pre => T >= 0 is
      N    : Integer;
      Dead : Boolean;
   begin
      if Conns (S).Dn_Len > 0 or else Conns (S).S_Eof then
         return;
      end if;
      Recv (Conns (S).Sfd, Dn (S), 0, Data_Max, N);
      if N = Again then
         return;
      end if;
      if Conns (S).Ph = Probing then
         if N > 0 and then Is_Handshake_Reply (Dn (S), N) then
            Conns (S).Ph := Relay;      --  группа подошла
         elsif N > 0 and then Conns (S).Grp + 1 < Chain_Length (Strat) then
            Conns (S).Dn_Len := 0;
            Escalate (S, T, "не рукопожатие в ответ, следующая группа: ");
            return;
         elsif N <= 0 then
            Escalate (S, T, "сброс после приветствия, следующая группа: ");
            return;
         else
            Conns (S).Ph := Relay;
         end if;
      elsif Conns (S).Ph = Wait_First then
         Conns (S).Ph := Relay;         --  сервер заговорил первым
      elsif Conns (S).Ph /= Relay then
         Free_Slot (S);
         return;
      end if;
      if N = 0 then
         Conns (S).S_Eof := True;
         Shutdown_Write (Conns (S).Cfd);
         return;
      elsif N < 0 then
         Free_Slot (S);
         return;
      end if;
      if Conns (S).Ka_Fast then
         Keepalive_Fast (Conns (S).Sfd, False);   --  сервер жив
         Conns (S).Ka_Fast := False;
      end if;
      Conns (S).Last_Dn := T;
      if Conns (S).Dn_Total < 1_000_000 then
         Conns (S).Dn_Total := Conns (S).Dn_Total + N;
      end if;
      Conns (S).Dn_Len := N;
      Conns (S).Dn_Off := 0;
      Flush_Dn (S, Dead);
      if Dead then
         Free_Slot (S);
      end if;
   end Server_Readable;

   procedure Udp_From_Client (S : Slot) is
      N        : Integer;
      Peer     : Endpoint;
      Ok       : Boolean;
      Ep       : Endpoint;
      Name_Off : Natural;
      Name_Len : Natural;
      Data_Off : Natural;
      Sent     : Integer;
   begin
      if Conns (S).Pending then
         return;
      end if;
      Recv_From (Conns (S).Ufd, Up (S), 0, Data_Max, N, Peer);
      if N <= 0 then
         return;
      end if;
      Conns (S).U_Peer := Peer;
      Parse_Udp (Up (S), N, Ok, Ep, Name_Off, Name_Len, Data_Off);
      if not Ok then
         return;
      end if;
      if Name_Len > 0 then
         --  Имя: то же, что в прошлый раз — адрес уже известен.
         if Conns (S).Un_Len = Name_Len and then Conns (S).Un_Ep.Kind /= No_Ip
           and then (for all I in 0 .. Name_Len - 1 =>
                       Un_Name (S) (I) = Up (S) (Name_Off + I))
         then
            Ep := (Conns (S).Un_Ep.Kind, Conns (S).Un_Ep.Addr, Ep.Port);
         else
            if Req_Busy (Req_Next) then
               return;
            end if;
            Resolve_Start (Req_Next, Up (S), Name_Off, Name_Len, Ok);
            if not Ok then
               return;
            end if;
            for I in 0 .. Name_Len - 1 loop
               Un_Name (S) (I) := Up (S) (Name_Off + I);
            end loop;
            Conns (S).Un_Len := Name_Len;
            Conns (S).Un_Ep := No_Endpoint;
            Req_Busy (Req_Next) := True;
            Req_Owner (Req_Next) := S;
            Conns (S).Req := Req_Next;
            Req_Next := (if Req_Next = Max_Req - 1 then 0 else Req_Next + 1);
            --  Датаграмма ждёт адреса в Up.
            Conns (S).Pending := True;
            Conns (S).Up_Len := N;
            return;
         end if;
      end if;
      Send_To (Conns (S).Vfd, Conns (S).V_V6, Up (S), Data_Off, N - Data_Off, Ep, Sent);
   end Udp_From_Client;

   procedure Udp_From_Net (S : Slot) is
      N     : Integer;
      Src   : Endpoint;
      Start : Natural;
      Sent  : Integer;
   begin
      Recv_From (Conns (S).Vfd, Dn (S), Udp_Data, Data_Max - Udp_Data, N, Src);
      if N <= 0 or else Src.Kind = No_Ip or else Conns (S).U_Peer.Kind = No_Ip then
         return;
      end if;
      Put_Udp_Header (Dn (S), Src, Start);
      Send_To (Conns (S).Ufd, False, Dn (S), Start, Udp_Data - Start + N,
               Conns (S).U_Peer, Sent);
   end Udp_From_Net;

   --  Ответ потока разрешения имён.
   procedure On_Resolved (Id : Req_Id; T : Ms) with Pre => T >= 0 is
      S_Ref : constant Slot_Ref := Req_Owner (Id);
      Ep    : Endpoint;
   begin
      Req_Busy (Id) := False;
      Req_Owner (Id) := 0;
      if S_Ref = 0 then
         return;
      end if;
      declare
         S : constant Slot := S_Ref;
      begin
         if Conns (S).Req /= Id then
            return;
         end if;
         Resolve_Result (Id, Ep);
         if Conns (S).Ph = Resolving then
            if Ep.Kind = No_Ip then
               if Stat_Log < 400 then
                  Bump (Stat_Log);
                  Log ("имя не разрешилось");
               end if;
               Fail_Socks (S, Rep_Host);
               return;
            end if;
            Conns (S).Dest := (Ep.Kind, Ep.Addr, Conns (S).Dest.Port);
            Start_Connect (S, T);
         elsif Conns (S).Ph = Udp_Ctl and then Conns (S).Pending then
            Conns (S).Pending := False;
            Conns (S).Un_Ep := Ep;
            if Ep.Kind /= No_Ip then
               declare
                  L        : constant Buf_Len := Conns (S).Up_Len;
                  Ok       : Boolean;
                  Hdr      : Endpoint;
                  Name_Off : Natural;
                  Name_Len : Natural;
                  Data_Off : Natural;
                  Sent     : Integer;
               begin
                  Parse_Udp (Up (S), L, Ok, Hdr, Name_Off, Name_Len, Data_Off);
                  if Ok then
                     Send_To (Conns (S).Vfd, Conns (S).V_V6, Up (S), Data_Off, L - Data_Off,
                              (Ep.Kind, Ep.Addr, Hdr.Port), Sent);
                  end if;
               end;
            end if;
            Conns (S).Up_Len := 0;
         end if;
      end;
   end On_Resolved;

   ----------------------------------------------------------------------
   --  Цикл
   ----------------------------------------------------------------------

   procedure Add_Pfd (Count : in out Natural; Fd : C_Int; Ev : C_Short;
                      S : Slot; Sd : Side)
     with Pre => Count <= Max_Pfd, Post => Count in Count'Old .. Max_Pfd
   is
   begin
      if Count < Max_Pfd and then Fd >= 0 then
         Pfds (Count) := (Fd, Ev, 0);
         Map_Slot (Count) := S;
         Map_Side (Count) := Sd;
         Count := Count + 1;
      end if;
   end Add_Pfd;

   procedure Build (Lfd, Pipe : C_Int; Count : out Natural)
     with Post => Count in 2 .. Max_Pfd
   is
      In_Out : constant C_Short := Ev_In + Ev_Out;
   begin
      Pfds (0) := (Lfd, Ev_In, 0);
      Pfds (1) := (Pipe, (if Pipe >= 0 then Ev_In else 0), 0);
      Map_Slot (0) := 0;
      Map_Slot (1) := 0;
      Count := 2;
      for S in Slot loop
         pragma Loop_Invariant (Count in 2 .. Max_Pfd);
         declare
            C : constant Conn := Conns (S);
            Dn_Wait : constant C_Short := (if C.Dn_Len > 0 then Ev_Out else 0);
         begin
            case C.Ph is
               when Free =>
                  null;
               when Greet | Request =>
                  Add_Pfd (Count, C.Cfd, Ev_In + Dn_Wait, S, Side_C);
               when Resolving =>
                  Add_Pfd (Count, C.Cfd, Dn_Wait, S, Side_C);
               when Connecting =>
                  Add_Pfd (Count, C.Cfd, Dn_Wait, S, Side_C);
                  Add_Pfd (Count, C.Sfd, Ev_Out, S, Side_S);
               when Wait_First =>
                  --  Приветствие в Up ждёт остатка или замера прыжков; уходит
                  --  оно только через Start_Data (нарезкой), не по готовности сокета.
                  Add_Pfd (Count, C.Cfd, Ev_In + Dn_Wait, S, Side_C);
                  Add_Pfd (Count, C.Sfd, Ev_In, S, Side_S);
               when Probing =>
                  Add_Pfd (Count, C.Cfd, Dn_Wait, S, Side_C);
                  Add_Pfd (Count, C.Sfd, (if C.Up_Len > 0 then In_Out else Ev_In), S, Side_S);
               when Relay =>
                  Add_Pfd (Count, C.Cfd,
                           (if C.Up_Len = 0 and not C.C_Eof then Ev_In else 0) + Dn_Wait,
                           S, Side_C);
                  Add_Pfd (Count, C.Sfd,
                           (if C.Dn_Len = 0 and not C.S_Eof then Ev_In else 0)
                           + (if C.Up_Len > 0 then Ev_Out else 0),
                           S, Side_S);
               when Udp_Ctl =>
                  Add_Pfd (Count, C.Cfd, Ev_In + Dn_Wait, S, Side_C);
                  Add_Pfd (Count, C.Ufd, (if C.Pending then 0 else Ev_In), S, Side_U);
                  Add_Pfd (Count, C.Vfd, Ev_In, S, Side_V);
            end case;
         end;
      end loop;
   end Build;

   procedure Accept_All (Lfd : C_Int; T : Ms) with Pre => T >= 0 is
      Fd : C_Int;
      S  : Slot_Ref;
   begin
      for K in 1 .. 64 loop
         Accept_One (Lfd, Fd);
         exit when Fd < 0;
         S := 0;
         for I in Slot loop
            if Conns (I).Ph = Free then
               S := I;
               exit;
            end if;
         end loop;
         if S = 0 then
            Close (Fd);       --  все места заняты
         else
            Conns (S) := Empty;
            Conns (S).Ph := Greet;
            Conns (S).Cfd := Fd;
            Conns (S).Deadline := Later (T, Greet_Ms);
         end if;
      end loop;
   end Accept_All;

   procedure Handle (I : Pfd_Index; T : Ms) with Pre => T >= 0 is
      S_Ref : constant Slot_Ref := Map_Slot (I);
      R     : constant C_Short := Pfds (I).Revents;
      Dead  : Boolean;
   begin
      if S_Ref = 0 or else R = 0 then
         return;
      end if;
      declare
         S : constant Slot := S_Ref;
      begin
         if Conns (S).Ph = Free then
            return;
         end if;
         case Map_Side (I) is
            when Side_C =>
               if Pfds (I).Fd /= Conns (S).Cfd then
                  return;
               end if;
               if Has_Fault (R) then
                  Free_Slot (S);
                  return;
               end if;
               if Has_Out (R) and then Conns (S).Dn_Len > 0 then
                  Flush_Dn (S, Dead);
                  if Dead then
                     Free_Slot (S);
                     return;
                  end if;
               end if;
               if Has_In (R) and then Conns (S).Ph /= Free then
                  Client_Readable (S, T);
               end if;
            when Side_S =>
               if Pfds (I).Fd /= Conns (S).Sfd then
                  return;
               end if;
               if Has_Fault (R) then
                  Free_Slot (S);
                  return;
               end if;
               if Conns (S).Ph = Connecting then
                  if Has_Out (R) then
                     On_Connected (S, T);
                  end if;
                  return;
               end if;
               if Has_Out (R) and then Conns (S).Up_Len > 0 then
                  Flush_Up (S, Dead);
                  if Dead then
                     if Conns (S).Ph = Probing then
                        Escalate (S, T, "сброс после приветствия, следующая группа: ");
                     else
                        Free_Slot (S);
                     end if;
                     return;
                  end if;
               end if;
               if Has_In (R) and then Conns (S).Ph /= Free then
                  Server_Readable (S, T);
               end if;
            when Side_U =>
               if Pfds (I).Fd = Conns (S).Ufd and then Has_In (R) then
                  Udp_From_Client (S);
               end if;
            when Side_V =>
               if Pfds (I).Fd = Conns (S).Vfd and then Has_In (R) then
                  Udp_From_Net (S);
               end if;
         end case;
         --  Оба конца закрыты и очереди пусты — соединение отработало.
         if Conns (S).Ph = Relay and then Conns (S).C_Eof and then Conns (S).S_Eof
           and then Conns (S).Up_Len = 0 and then Conns (S).Dn_Len = 0
         then
            Free_Slot (S);
         end if;
      end;
   end Handle;

   --  Заморозка: рукопожатие прошло, сервер прислал немного и замолчал, а
   --  ядро трижды подряд безответно повторило отправку — ТСПУ заглушил поток.
   --  Само соединение не спасти; следующее к этому адресу пойдёт с подставой.
   --  Закрываем сразу, если подставу уже есть чем послать (MD5 или известно
   --  расстояние), иначе — когда замер прыжков будет готов (Timers): браузер
   --  тут же повторит запрос, и повтор должен уйти уже с подставой.
   procedure Check_Freeze (S : Slot; T : Ms) with Pre => T >= 0 is
      Frozen  : Boolean;
      Suspect : Boolean;
      H       : Natural;
      Af      : constant Natural := Anti_Freeze (Strat);
   begin
      Tcp_Frozen (Conns (S).Sfd, Frozen, Suspect);
      if not Frozen then
         if Suspect and then not Md5_Ok then
            Hops_To (Conns (S).Dest, True, H);   --  заранее: к закрытию будет готов
         end if;
         return;
      end if;
      Conns (S).Froze := True;
      Bump (Stat_Frz);
      Net_Put (Conns (S).Dest);
      Hops_To (Conns (S).Dest, True, H);
      if Af < Chain_Length (Strat) and then Af /= Conns (S).Grp then
         Cache_Put (Conns (S).Dest, Af);
         if Stat_Log < 400 then
            Bump (Stat_Log);
            Log_Ep ("поток заморожен после рукопожатия, к адресу дальше с подставой; пришло байт: ",
                    Conns (S).Dest, Conns (S).Dn_Total);
         end if;
         if Md5_Ok or else H > 0 then
            Free_Slot (S);
         else
            Conns (S).Deadline := Later (T, Freeze_Ms);
         end if;
      else
         if Stat_Log < 400 then
            Bump (Stat_Log);
            Log_Ep ("поток заморожен и с подставой; пришло байт: ",
                    Conns (S).Dest, Conns (S).Dn_Total);
         end if;
         Free_Slot (S);
      end if;
   end Check_Freeze;

   procedure Timers (T : Ms) with Pre => T >= 0 is
   begin
      for S in Slot loop
         if Conns (S).Ph /= Free and then Conns (S).Deadline > 0
           and then T >= Conns (S).Deadline
         then
            Conns (S).Deadline := 0;
            case Conns (S).Ph is
               when Probing =>
                  if Conns (S).Grp + 1 < Chain_Length (Strat) then
                     Escalate (S, T, "сервер молчит на приветствие, следующая группа: ");
                  else
                     Conns (S).Ph := Relay;
                  end if;
               when Wait_First =>
                  Start_Data (S, T);    --  приветствие так и не дошло целиком
               when Greet | Request =>
                  Free_Slot (S);
               when Resolving | Connecting =>
                  Fail_Socks (S, Rep_Host);   --  имя или сервер не ответили вовремя
               when Relay =>
                  if Conns (S).Froze then
                     Free_Slot (S);   --  замер прыжков так и не успел
                  end if;
               when others =>
                  null;
            end case;
         elsif Conns (S).Ph = Probing and then Conns (S).Deadline > 0
           and then Conns (S).Deadline - T <= Probe_Ms - 600
         then
            declare
               Stuck : Boolean;
            begin
               Tcp_Stuck (Conns (S).Sfd, Stuck);
               if Stuck then
                  Conns (S).Deadline := 0;
                  if Conns (S).Grp + 1 < Chain_Length (Strat) then
                     Escalate (S, T, "путь заглушён после нарезки, следующая группа: ");
                  else
                     if Stat_Log < 400 then
                        Bump (Stat_Log);
                        Log_Ep ("путь заглушён после нарезки, групп больше нет: ",
                                Conns (S).Dest, Conns (S).Grp);
                     end if;
                     Conns (S).Ph := Relay;
                  end if;
               end if;
            end;
         elsif Conns (S).Ph = Relay and then Conns (S).Froze then
            declare
               H : Natural;
            begin
               Hops_To (Conns (S).Dest, False, H);
               if H > 0 then
                  Free_Slot (S);
               end if;
            end;
         elsif Conns (S).Ph = Wait_First and then Conns (S).Hop_Wait
           and then Conns (S).Deadline > 0
         then
            --  Приветствие ждёт замера прыжков: готов — режем и шлём.
            declare
               H : Natural;
            begin
               Hops_To (Conns (S).Dest, False, H);
               if H > 0 then
                  Conns (S).Deadline := 0;
                  Start_Data (S, T);
               end if;
            end;
         elsif Conns (S).Ph = Relay and then Conns (S).Tls and then not Conns (S).S_Eof
           and then Conns (S).Deadline = 0
           and then Conns (S).Dn_Total in 1 .. 262_144
           and then Conns (S).Last_Dn <= T - Quiet_Ms
           and then Conns (S).Last_Dn >= T - 12_000
         then
            --  Сервер замолчал в начале потока: спрашиваем его keepalive раз
            --  в секунду и смотрим, отвечает ли.
            if not Conns (S).Ka_Fast then
               Keepalive_Fast (Conns (S).Sfd, True);
               Conns (S).Ka_Fast := True;
            end if;
            Check_Freeze (S, T);
         elsif Conns (S).Ph = Relay and then Conns (S).Ka_Fast
           and then Conns (S).Last_Dn < T - 12_000
         then
            --  Пауза затянулась, но это не заморозка — живое соединение
            --  не должно будить радио каждую секунду.
            Keepalive_Fast (Conns (S).Sfd, False);
            Conns (S).Ka_Fast := False;
         end if;
      end loop;
   end Timers;

   procedure Run (Port : Natural; Strategy : Natural; Code : out Integer) is
      Lfd   : C_Int;
      Pipe  : C_Int;
      Count : Natural;
      R     : Integer;
      T     : Ms;
      Id    : Req_Id;
      Got   : Boolean;
   begin
      Code := 0;
      Strat := (if Strategy < Strategy_Count
                  or else Strategy in Test_Base .. Strat_Index'Last
                then Strategy else 0);
      Tcp_Listen (Port, Lfd);
      if Lfd < 0 then
         Log_Num ("щит: не занять порт ", Port);
         Code := -1;
         return;
      end if;
      Resolver_Init (Pipe);
      Md5_Supported (Md5_Ok);
      Log_Num ("щит: подпись TCP-MD5 в ядре (1 — есть) ", (if Md5_Ok then 1 else 0));
      Log_Num ("щит SPARK слушает 127.0.0.1, стратегия ", Strat);
      Now (T);
      Next_Stat := Later (T, 60_000);
      loop
         Build (Lfd, Pipe, Count);
         Poll (Pfds, Count, 250, R);
         Now (T);
         if R > 0 then
            if Has_In (Pfds (0).Revents) then
               Accept_All (Lfd, T);
            end if;
            if Pipe >= 0 and then Has_In (Pfds (1).Revents) then
               for K in 1 .. 256 loop
                  Resolve_Next (Pipe, Id, Got);
                  exit when not Got;
                  On_Resolved (Id, T);
               end loop;
            end if;
            for I in 2 .. Count - 1 loop
               Handle (I, T);
            end loop;
         end if;
         Timers (T);
         if T >= Next_Stat then
            Next_Stat := Later (T, 60_000);
            Log_Num ("щит: соединений всего ", Stat_Conn);
            Log_Num ("щит: переходов на следующую группу ", Stat_Esc);
            Log_Num ("щит: заморозок после рукопожатия ", Stat_Frz);
         end if;
      end loop;
   end Run;

end Zen_Shield;
