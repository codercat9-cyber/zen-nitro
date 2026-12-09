--  Zen Nitro — разбор всего, что щит читает из сети и от приложений:
--  SOCKS5 (запросы sing-box и Xray), TLS ClientHello (имя сервера, SNI),
--  ответ сервера, UDP-заголовки SOCKS. И план нарезки первого пакета.
--
--  Весь пакет — SPARK с доказательством отсутствия ошибок времени
--  исполнения: ни один байт не читается за пределами буфера, ни одно
--  сложение не переполняется, при любых входных данных. Именно здесь у
--  ByeDPI (C) были падения — здесь у нас доказательство.
--
--  Copyright (C) 2026 Zen Nitro. GPL-3.0.

with Zen_Types; use Zen_Types;

package Zen_Wire with SPARK_Mode is

   function U16 (B : Buf; I : Buf_Index) return Natural is
     (Natural (B (I)) * 256 + Natural (B (I + 1)))
     with Pre => I < Buf_Cap - 1, Post => U16'Result <= 65_535;

   ----------------------------------------------------------------------
   --  TLS
   ----------------------------------------------------------------------

   function Is_Client_Hello (B : Buf; L : Buf_Len) return Boolean is
     (L >= 6 and then B (0) = 16#16# and then B (1) = 3 and then B (5) = 1);

   --  Размер первой TLS-записи целиком (заголовок 5 байт + тело).
   function Record_Size (B : Buf; L : Buf_Len) return Natural is
     (if L >= 5 then 5 + U16 (B, 3) else 0);

   --  Имя сервера в ClientHello: смещение и длина внутри B (0 .. L - 1).
   procedure Find_Sni (B : Buf; L : Buf_Len;
                       Found : out Boolean; Off : out Natural; Len : out Natural)
     with Post => Off <= L and then Len <= L - Off
                  and then (if Found then Off >= 1 and Len >= 1);

   --  Первые байты ответа сервера похожи на TLS-рукопожатие (ServerHello).
   function Is_Handshake_Reply (B : Buf; L : Buf_Len) return Boolean is
     (L >= 1 and then B (0) = 16#16#
      and then (L < 2 or else B (1) = 3)
      and then (L < 6 or else B (5) = 2));

   --  Разрезать первую TLS-запись на две в точке At_Pos: в буфер вставляется
   --  заголовок второй записи (5 байт). DPI, собирающий запись целиком,
   --  видит имя сервера разорванным.
   procedure Split_Record (B : in out Buf; L : in out Buf_Len; At_Pos : Natural;
                           Ok : out Boolean)
     with Post => (if Ok then L = L'Old + 5 else L = L'Old);

   ----------------------------------------------------------------------
   --  SOCKS5
   ----------------------------------------------------------------------

   type Parse_Status is (Need_More, Bad, Done);

   --  Приветствие: VER=5, NMETHODS, METHODS. Нужен метод 0 (без пароля).
   procedure Parse_Greeting (B : Buf; L : Buf_Len;
                             St : out Parse_Status; Used : out Natural)
     with Post => Used <= L;

   Cmd_Connect   : constant := 1;
   Cmd_Udp_Assoc : constant := 3;

   --  Запрос: VER CMD RSV ATYP ADDR PORT, начиная с From.
   --  Если адрес — имя, Ep.Kind = No_Ip, а имя лежит в B (Name_Off ..).
   procedure Parse_Request (B : Buf; From : Buf_Len; L : Buf_Len;
                            St : out Parse_Status; Cmd : out Natural;
                            Ep : out Endpoint;
                            Name_Off : out Natural; Name_Len : out Natural;
                            Used : out Natural)
     with Pre  => From <= L,
          Post => Used <= L - From
                  and (if St = Done and Name_Len > 0 then
                         Name_Len <= 255 and Name_Off >= From
                         and Name_Off + Name_Len <= L);

   --  UDP-датаграмма от клиента: RSV RSV FRAG ATYP ADDR PORT DATA.
   procedure Parse_Udp (B : Buf; L : Buf_Len; Ok : out Boolean;
                        Ep : out Endpoint;
                        Name_Off : out Natural; Name_Len : out Natural;
                        Data_Off : out Natural)
     with Post => Data_Off <= L
                  and (if Ok and Name_Len > 0 then
                         Name_Len <= 255 and Name_Off + Name_Len <= L);

   --  Ответ клиенту: данные уже лежат с Udp_Data, заголовок кладём перед ними.
   Udp_Data : constant := 22;
   procedure Put_Udp_Header (B : in out Buf; Ep : Endpoint; Start : out Natural)
     with Pre  => Ep.Kind /= No_Ip,
          Post => Start <= Udp_Data;

   ----------------------------------------------------------------------
   --  План нарезки
   ----------------------------------------------------------------------

   type Cut_Mode is (Plain, Disorder, Urgent, Fake);
   type Base_Kind is (From_Start, From_Sni, Sni_Mid, Sni_End, From_End);
   subtype Shift is Integer range -64 .. 64;

   type Step is record
      Mode : Cut_Mode;
      Base : Base_Kind;
      Dx   : Shift;
   end record;

   Max_Steps : constant := 6;
   subtype Step_Count is Natural range 0 .. Max_Steps;
   type Steps is array (1 .. Max_Steps) of Step;

   type Group is record
      Count     : Step_Count;
      S         : Steps;
      Rec_Split : Boolean;      --  разрезать TLS-запись
      Rec_Base  : Base_Kind;
      Rec_Dx    : Shift;
      Fake_Ttl  : Positive range 1 .. 255;
   end record;

   type Cut is record
      Pos  : Natural;
      Mode : Cut_Mode;
   end record;
   type Cuts is array (1 .. Max_Steps) of Cut;

   function Position (Base : Base_Kind; Dx : Shift; L : Buf_Len;
                      Sni_Found : Boolean; Sni_Off, Sni_Len : Natural) return Integer
     with Pre => Sni_Off <= Buf_Cap and Sni_Len <= Buf_Cap;

   --  Точки разреза строго по возрастанию, каждая внутри данных (1 .. L-1).
   procedure Plan (G : Group; L : Buf_Len;
                   Sni_Found : Boolean; Sni_Off, Sni_Len : Natural;
                   C : out Cuts; N : out Step_Count)
     with Pre  => Sni_Off <= Buf_Cap and Sni_Len <= Buf_Cap,
          Post => (for all I in 1 .. N =>
                     C (I).Pos in 1 .. L - 1
                     and (if I > 1 then C (I - 1).Pos < C (I).Pos));

   --  Подставное приветствие: копия настоящего, но имя сервера заменено
   --  именем настоящего незапрещённого сайта той же длины (*.vk.com, mail.ru,
   --  vk.com, ya.ru). ТСПУ относит поток к тому имени, которое прочитал
   --  первым, и с известным незапрещённым именем не «морозит» поток к
   --  зарубежному хостингу после 10–20 КБ. Замеры на Cloudflare (08–09.12):
   --  нарезка без подставы и подстава со случайным именем — мёрзнут;
   --  *.vk.com, *.google.com, *.iana.org — нет.
   procedure Make_Decoy (Src : Buf; Sni_Found : Boolean; Sni_Off, Sni_Len : Natural;
                         Seed : Natural; D : out Buf)
     with Pre => (if Sni_Found then Sni_Off <= Buf_Cap and Sni_Len <= Buf_Cap - Sni_Off);

end Zen_Wire;
