--  Zen Nitro — тонкая прослойка к libc цели (bionic на Android, glibc на ПК).
--
--  Спецификация — SPARK: каждый вызов описан контрактом, и доказательство
--  щита опирается только на эти контракты (сколько байт может вернуть recv,
--  что дескриптор либо -1, либо настоящий). Тело — обычная Ada без SPARK:
--  там адреса и вызовы ядра, это граница доверия, её держим минимальной.
--
--  Copyright (C) 2026 Zen Nitro. GPL-3.0.

with Zen_Abi;
with Zen_Types; use Zen_Types;

package Zen_Sys with
  SPARK_Mode,
  Abstract_State => (OS with External => (Async_Readers, Async_Writers,
                                           Effective_Reads, Effective_Writes))
is
   No_Fd : constant C_Int := -1;

   --  Итог ввода-вывода: >0 — байты, 0 — конец потока, Again — сейчас
   --  нельзя (неблокирующий сокет), Failed — ошибка.
   Again  : constant := -2;
   Failed : constant := -1;

   ----------------------------------------------------------------------
   --  TCP
   ----------------------------------------------------------------------

   procedure Tcp_Listen (Port : Natural; Fd : out C_Int)
     with Global => (In_Out => OS);

   procedure Accept_One (Lfd : C_Int; Fd : out C_Int)
     with Global => (In_Out => OS);

   --  Неблокирующее соединение. Started = соединение пошло (или уже есть).
   procedure Tcp_Connect (Ep : Endpoint; Fd : out C_Int; Started : out Boolean)
     with Global => (In_Out => OS), Post => (if Started then Fd >= 0);

   --  Итог соединения: 0 — установлено, иначе код ошибки.
   procedure Connect_Error (Fd : C_Int; Err : out C_Int)
     with Global => (In_Out => OS);

   procedure Recv (Fd : C_Int; B : in out Buf; From : Buf_Len; Max : Buf_Len;
                   N : out Integer)
     with Global => (In_Out => OS),
          Pre    => From + Max <= Buf_Cap,
          Post   => N in Again .. Max;

   procedure Send (Fd : C_Int; B : Buf; From : Buf_Len; Count : Buf_Len;
                   N : out Integer)
     with Global => (In_Out => OS),
          Pre    => From + Count <= Buf_Cap,
          Post   => N in Again .. Count;

   --  Отправка, где последний байт куска уходит срочными данными (URG):
   --  получатель его не увидит, а DPI, не умеющий URG, — увидит.
   procedure Send_Urgent (Fd : C_Int; B : Buf; From : Buf_Len; Count : Buf_Len;
                          N : out Integer)
     with Global => (In_Out => OS),
          Pre    => From + Count <= Buf_Cap and Count >= 1,
          Post   => N in Again .. Count;

   procedure Close (Fd : in out C_Int)
     with Global => (In_Out => OS), Post => Fd = No_Fd;

   procedure Shutdown_Write (Fd : C_Int)
     with Global => (In_Out => OS);

   --  TTL (IPv4) или предел прыжков (IPv6) исходящих сегментов.
   procedure Get_Ttl (Fd : C_Int; V6 : Boolean; Ttl : out Integer)
     with Global => (In_Out => OS), Post => Ttl in 1 .. 255;

   procedure Set_Ttl (Fd : C_Int; V6 : Boolean; Ttl : Integer)
     with Global => (In_Out => OS), Pre => Ttl in 1 .. 255;

   --  Дождаться, пока ядро выпустит всё записанное в сеть (tcpi_notsent_bytes
   --  = 0): TTL и подмена данных действуют в момент выхода сегмента.
   procedure Wait_Sent (Fd : C_Int)
     with Global => (In_Out => OS);

   --  Данные ушли, а сервер не подтвердил ни байта и ядро уже дважды
   --  повторило отправку: путь глушат (так ТСПУ отвечает на неудачную
   --  нарезку). Не ждём ответа сервера вслепую.
   procedure Tcp_Stuck (Fd : C_Int; Stuck : out Boolean)
     with Global => (In_Out => OS);

   --  Соединение замёрзло: ядро трижды подряд повторило отправку или дважды
   --  безответно спросило сервер проверкой keepalive. Так ТСПУ «морозит»
   --  поток к зарубежному хостингу (Cloudflare и др.), когда не узнал в нём
   --  имени настоящего сайта: первые 10–20 КБ проходят, потом путь глохнет насовсем
   --  в обе стороны.
   procedure Tcp_Frozen (Fd : C_Int; Frozen : out Boolean; Suspect : out Boolean)
     with Global => (In_Out => OS);
   --  Suspect — первый тревожный признак (одна проверка без ответа или два
   --  повтора): пора заранее мерить расстояние до сервера.

   --  Частые проверки keepalive (раз в секунду) — пока сервер подозрительно
   --  молчит: браузер после запроса может ничего не слать, и без проверок
   --  заморозку не отличить от паузы. Fast = False — обратно к редким
   --  (иначе живое соединение будило бы радио каждую секунду).
   procedure Keepalive_Fast (Fd : C_Int; Fast : Boolean)
     with Global => (In_Out => OS);

   --  Умеет ли ядро подпись TCP-MD5. В ядрах Android (GKI) её нет.
   procedure Md5_Supported (Ok : out Boolean)
     with Global => (In_Out => OS);

   --  Для проверки на ПК: вести себя так, будто ядро не умеет TCP-MD5 (как
   --  на Android). Зовёт только проверочная программа zen-shield.
   procedure Pretend_No_Md5
     with Global => (In_Out => OS);

   --  Расстояние до сервера в прыжках: наименьший TTL, с которым SYN до
   --  него доходит. Меряется в отдельном потоке одиночными SYN (двоичный
   --  поиск, без пачек — пачки SYN сеть режет), результат запоминается для
   --  адреса. H = 0 — пока не знаем; Start — запустить замер, если его ещё
   --  не было. Подстава с TTL = H - 1 проходит все DPI по пути, но до
   --  сервера не долетает — и подпись MD5 для этого не нужна.
   procedure Hops_To (Ep : Endpoint; Start : Boolean; H : out Natural)
     with Global => (In_Out => OS), Post => H <= 64;

   --  Подставной кусок: в сеть с малым TTL уходит Decoy, а повтор того же
   --  участка последовательности несёт Real (vmsplice из общей страницы).
   procedure Send_Fake (Fd : C_Int; V6 : Boolean; Real, Decoy : Buf;
                        From : Buf_Len; Count : Buf_Len;
                        Fake_Ttl, Def_Ttl : Integer; Ok : out Boolean)
     with Global => (In_Out => OS),
          Pre    => From + Count <= Buf_Cap and Count >= 1
                    and Fake_Ttl in 1 .. 255 and Def_Ttl in 1 .. 255;

   ----------------------------------------------------------------------
   --  UDP
   ----------------------------------------------------------------------

   procedure Udp_Local (Fd : out C_Int; Port : out Natural)
     with Global => (In_Out => OS), Post => Port <= 65_535;

   procedure Udp_Out (Fd : out C_Int; V6 : out Boolean)
     with Global => (In_Out => OS);

   procedure Recv_From (Fd : C_Int; B : in out Buf; From : Buf_Len; Max : Buf_Len;
                        N : out Integer; Peer : out Endpoint)
     with Global => (In_Out => OS),
          Pre    => From + Max <= Buf_Cap,
          Post   => N in Again .. Max;

   procedure Send_To (Fd : C_Int; Sock_V6 : Boolean; B : Buf; From : Buf_Len;
                      Count : Buf_Len; Peer : Endpoint; N : out Integer)
     with Global => (In_Out => OS),
          Pre    => From + Count <= Buf_Cap,
          Post   => N in Again .. Count;

   ----------------------------------------------------------------------
   --  poll
   ----------------------------------------------------------------------

   Max_Pfd : constant := 2_048;
   subtype Pfd_Index is Natural range 0 .. Max_Pfd - 1;
   type Pfd is record
      Fd      : C_Int;
      Events  : C_Short;
      Revents : C_Short;
   end record with Convention => C;
   type Pfd_Array is array (Pfd_Index) of Pfd with Convention => C;

   Ev_In  : constant C_Short := Zen_Abi.POLLIN;
   Ev_Out : constant C_Short := Zen_Abi.POLLOUT;

   type U16 is mod 2 ** 16;
   Ev_Err : constant U16 := Zen_Abi.POLLERR + Zen_Abi.POLLHUP;

   --  Читать: есть данные, конец или ошибка (recv скажет, что именно).
   function Has_In (R : C_Short) return Boolean is
     ((U16'Mod (R) and (U16 (Zen_Abi.POLLIN) or Ev_Err)) /= 0);
   function Has_Out (R : C_Short) return Boolean is
     ((U16'Mod (R) and (U16 (Zen_Abi.POLLOUT) or Ev_Err)) /= 0);
   function Has_Fault (R : C_Short) return Boolean is
     ((U16'Mod (R) and U16 (Zen_Abi.POLLNVAL)) /= 0);

   procedure Poll (P : in out Pfd_Array; Count : Natural; Timeout_Ms : Integer;
                   R : out Integer)
     with Global => (In_Out => OS), Pre => Count <= Max_Pfd;

   ----------------------------------------------------------------------
   --  Имена: getaddrinfo в отдельном потоке, ответ через канал.
   ----------------------------------------------------------------------

   Max_Name : constant := 255;
   Max_Req  : constant := 1_024;
   subtype Req_Id is Natural range 0 .. Max_Req - 1;

   procedure Resolver_Init (Pipe_Fd : out C_Int)
     with Global => (In_Out => OS);

   --  Запустить разрешение имени B(From .. From + Len - 1).
   procedure Resolve_Start (Id : Req_Id; B : Buf; From : Buf_Len; Len : Natural;
                            Ok : out Boolean)
     with Global => (In_Out => OS),
          Pre    => Len in 1 .. Max_Name and From + Len <= Buf_Cap;

   --  Следующий готовый запрос из канала (False — пока нет).
   procedure Resolve_Next (Pipe_Fd : C_Int; Id : out Req_Id; Got : out Boolean)
     with Global => (In_Out => OS);

   procedure Resolve_Result (Id : Req_Id; Ep : out Endpoint)
     with Global => (In_Out => OS);

   ----------------------------------------------------------------------
   --  Время, журнал, случайность
   ----------------------------------------------------------------------

   procedure Now (T : out Ms)
     with Global => (In_Out => OS), Post => T >= 0 and T <= 2 ** 60;

   procedure Sleep_Ms (N : Natural)
     with Global => (In_Out => OS);

   procedure Log (Msg : String)
     with Global => (In_Out => OS);

   procedure Log_Num (Msg : String; V : Integer)
     with Global => (In_Out => OS);

   procedure Log_Ep (Msg : String; Ep : Endpoint; V : Integer)
     with Global => (In_Out => OS);

   procedure Random (V : out Natural)
     with Global => (In_Out => OS);
end Zen_Sys;
