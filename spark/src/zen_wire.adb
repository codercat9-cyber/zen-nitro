--  Zen Nitro — разбор входящих байтов (SPARK, доказано).
--  Copyright (C) 2026 Zen Nitro. GPL-3.0.

package body Zen_Wire with SPARK_Mode is

   ----------------------------------------------------------------------
   --  TLS
   ----------------------------------------------------------------------

   procedure Find_Sni (B : Buf; L : Buf_Len;
                       Found : out Boolean; Off : out Natural; Len : out Natural)
   is
      P       : Natural;
      Ext_End : Natural;
   begin
      Found := False;
      Off := 0;
      Len := 0;
      if not Is_Client_Hello (B, L) then
         return;
      end if;
      --  5 — заголовок записи, 4 — заголовок рукопожатия, 2 — версия,
      --  32 — случайное число. Дальше: идентификатор сессии.
      P := 43;
      if P + 1 > L then
         return;
      end if;
      P := P + 1 + Natural (B (P));
      if P + 2 > L then
         return;
      end if;
      P := P + 2 + U16 (B, P);          --  наборы шифров
      if P + 1 > L then
         return;
      end if;
      P := P + 1 + Natural (B (P));     --  методы сжатия
      if P + 2 > L then
         return;
      end if;
      Ext_End := Natural'Min (P + 2 + U16 (B, P), L);
      P := P + 2;
      while P + 4 <= Ext_End loop
         pragma Loop_Invariant (Ext_End <= L and P + 4 <= Ext_End);
         pragma Loop_Variant (Increases => P);
         declare
            T  : constant Natural := U16 (B, P);
            El : constant Natural := U16 (B, P + 2);
         begin
            if T = 0 then
               --  server_name: длина списка (2), тип (1) = 0, длина имени (2), имя.
               if P + 9 <= L and then B (P + 6) = 0 then
                  declare
                     N : constant Natural := U16 (B, P + 7);
                  begin
                     if N >= 1 and then P + 9 + N <= L then
                        Found := True;
                        Off := P + 9;
                        Len := N;
                     end if;
                  end;
               end if;
               return;
            end if;
            P := P + 4 + El;
         end;
      end loop;
   end Find_Sni;

   procedure Split_Record (B : in out Buf; L : in out Buf_Len; At_Pos : Natural;
                           Ok : out Boolean)
   is
      Rs : Natural;
   begin
      Ok := False;
      if L < 6 or else L > Buf_Cap - 5 or else B (0) /= 16#16# then
         return;
      end if;
      Rs := Record_Size (B, L);
      if Rs > L or else At_Pos <= 5 or else At_Pos >= Rs then
         return;
      end if;
      for I in reverse At_Pos .. L - 1 loop
         B (I + 5) := B (I);
      end loop;
      declare
         First_Len  : constant Natural := At_Pos - 5;
         Second_Len : constant Natural := Rs - At_Pos;
      begin
         B (At_Pos) := B (0);
         B (At_Pos + 1) := B (1);
         B (At_Pos + 2) := B (2);
         B (At_Pos + 3) := Byte (Second_Len / 256);
         B (At_Pos + 4) := Byte (Second_Len mod 256);
         B (3) := Byte (First_Len / 256);
         B (4) := Byte (First_Len mod 256);
      end;
      L := L + 5;
      Ok := True;
   end Split_Record;

   ----------------------------------------------------------------------
   --  SOCKS5
   ----------------------------------------------------------------------

   procedure Parse_Greeting (B : Buf; L : Buf_Len;
                             St : out Parse_Status; Used : out Natural)
   is
   begin
      Used := 0;
      if L < 2 then
         St := Need_More;
         return;
      end if;
      if B (0) /= 5 then
         St := Bad;
         return;
      end if;
      declare
         N : constant Natural := Natural (B (1));
      begin
         if L < 2 + N then
            St := Need_More;
            return;
         end if;
         for I in 2 .. 1 + N loop
            if B (I) = 0 then
               St := Done;
               Used := 2 + N;
               return;
            end if;
         end loop;
         St := Bad;
      end;
   end Parse_Greeting;

   procedure Parse_Request (B : Buf; From : Buf_Len; L : Buf_Len;
                            St : out Parse_Status; Cmd : out Natural;
                            Ep : out Endpoint;
                            Name_Off : out Natural; Name_Len : out Natural;
                            Used : out Natural)
   is
      Rest : constant Natural := L - From;
   begin
      St := Need_More;
      Cmd := 0;
      Ep := No_Endpoint;
      Name_Off := 0;
      Name_Len := 0;
      Used := 0;
      if Rest < 4 then
         return;
      end if;
      if B (From) /= 5 then
         St := Bad;
         return;
      end if;
      Cmd := Natural (B (From + 1));
      case B (From + 3) is
         when 1 =>
            if Rest < 10 then
               return;
            end if;
            Ep.Kind := Ip4;
            Ep.Addr (0 .. 3) := B (From + 4 .. From + 7);
            Ep.Port := U16 (B, From + 8);
            Used := 10;
         when 4 =>
            if Rest < 22 then
               return;
            end if;
            Ep.Kind := Ip6;
            Ep.Addr := B (From + 4 .. From + 19);
            Ep.Port := U16 (B, From + 20);
            Used := 22;
         when 3 =>
            if Rest < 5 then
               return;
            end if;
            declare
               N : constant Natural := Natural (B (From + 4));
            begin
               if N = 0 then
                  St := Bad;
                  return;
               end if;
               if Rest < 7 + N then
                  return;
               end if;
               Name_Off := From + 5;
               Name_Len := N;
               Ep.Port := U16 (B, From + 5 + N);
               Used := 7 + N;
            end;
         when others =>
            St := Bad;
            return;
      end case;
      St := Done;
   end Parse_Request;

   procedure Parse_Udp (B : Buf; L : Buf_Len; Ok : out Boolean;
                        Ep : out Endpoint;
                        Name_Off : out Natural; Name_Len : out Natural;
                        Data_Off : out Natural)
   is
   begin
      Ok := False;
      Ep := No_Endpoint;
      Name_Off := 0;
      Name_Len := 0;
      Data_Off := 0;
      if L < 4 or else B (2) /= 0 then
         return;
      end if;
      case B (3) is
         when 1 =>
            if L < 10 then
               return;
            end if;
            Ep.Kind := Ip4;
            Ep.Addr (0 .. 3) := B (4 .. 7);
            Ep.Port := U16 (B, 8);
            Data_Off := 10;
         when 4 =>
            if L < 22 then
               return;
            end if;
            Ep.Kind := Ip6;
            Ep.Addr := B (4 .. 19);
            Ep.Port := U16 (B, 20);
            Data_Off := 22;
         when 3 =>
            if L < 5 then
               return;
            end if;
            declare
               N : constant Natural := Natural (B (4));
            begin
               if N = 0 or else L < 7 + N then
                  return;
               end if;
               Name_Off := 5;
               Name_Len := N;
               Ep.Port := U16 (B, 5 + N);
               Data_Off := 7 + N;
            end;
         when others =>
            return;
      end case;
      Ok := True;
   end Parse_Udp;

   procedure Put_Udp_Header (B : in out Buf; Ep : Endpoint; Start : out Natural) is
      Hi : constant Byte := Byte (Ep.Port / 256);
      Lo : constant Byte := Byte (Ep.Port mod 256);
   begin
      if Ep.Kind = Ip4 then
         Start := 12;
         B (12) := 0;
         B (13) := 0;
         B (14) := 0;
         B (15) := 1;
         B (16 .. 19) := Ep.Addr (0 .. 3);
      else
         Start := 0;
         B (0) := 0;
         B (1) := 0;
         B (2) := 0;
         B (3) := 4;
         B (4 .. 19) := Ep.Addr;
      end if;
      B (20) := Hi;
      B (21) := Lo;
   end Put_Udp_Header;

   ----------------------------------------------------------------------
   --  План нарезки
   ----------------------------------------------------------------------

   function Position (Base : Base_Kind; Dx : Shift; L : Buf_Len;
                      Sni_Found : Boolean; Sni_Off, Sni_Len : Natural) return Integer
   is
     (case Base is
         when From_Start => Dx,
         when From_Sni   => (if Sni_Found then Sni_Off + Dx else -1),
         when Sni_Mid    => (if Sni_Found then Sni_Off + Sni_Len / 2 + Dx else -1),
         when Sni_End    => (if Sni_Found then Sni_Off + Sni_Len + Dx else -1),
         when From_End   => L + Dx);

   procedure Plan (G : Group; L : Buf_Len;
                   Sni_Found : Boolean; Sni_Off, Sni_Len : Natural;
                   C : out Cuts; N : out Step_Count)
   is
      Last : Natural := 0;
      P    : Integer;
   begin
      C := (others => (0, Plain));
      N := 0;
      for I in 1 .. G.Count loop
         pragma Loop_Invariant
           (N < I
            and (if N = 0 then Last = 0 else Last = C (N).Pos)
            and (for all J in 1 .. N =>
                   C (J).Pos in 1 .. L - 1
                   and (if J > 1 then C (J - 1).Pos < C (J).Pos)));
         P := Position (G.S (I).Base, G.S (I).Dx, L, Sni_Found, Sni_Off, Sni_Len);
         if P > Last and then P <= L - 1 then
            N := N + 1;
            C (N) := (P, G.S (I).Mode);
            Last := P;
         end if;
      end loop;
   end Plan;

   procedure Make_Decoy (Src : Buf; Sni_Found : Boolean; Sni_Off, Sni_Len : Natural;
                         Seed : Natural; D : out Buf)
   is
      R    : Natural := Seed mod 1_000_003;
      Vk   : constant Bytes (0 .. 6) := (46, 118, 107, 46, 99, 111, 109);    --  ".vk.com"
      Mail : constant Bytes (0 .. 6) := (109, 97, 105, 108, 46, 114, 117);   --  "mail.ru"
      Ya   : constant Bytes (0 .. 4) := (121, 97, 46, 114, 117);             --  "ya.ru"
   begin
      D := Src;
      if not Sni_Found or else Sni_Len = 0 then
         return;
      end if;
      if Sni_Len >= 8 then
         --  Случайный поддомен + «.vk.com»: случайный, чтобы подстава не
         --  была одинаковой из раза в раз.
         for I in Sni_Off .. Sni_Off + Sni_Len - 8 loop
            pragma Loop_Invariant (R < 1_000_003);
            R := (R * 1_103 + 12_345) mod 1_000_003;
            D (I) := Byte (97 + R mod 26);
         end loop;
         D (Sni_Off + Sni_Len - 7 .. Sni_Off + Sni_Len - 1) := Vk;
      elsif Sni_Len = 7 then
         D (Sni_Off .. Sni_Off + 6) := Mail;
      elsif Sni_Len = 6 then
         D (Sni_Off .. Sni_Off + 5) := Vk (1 .. 6);
      elsif Sni_Len = 5 then
         D (Sni_Off .. Sni_Off + 4) := Ya;
      else
         --  Имя короче пяти букв: разрешённого той же длины не подобрать.
         for I in Sni_Off .. Sni_Off + Sni_Len - 1 loop
            pragma Loop_Invariant (R < 1_000_003);
            if D (I) /= 46 and then D (I) /= 45 then   --  '.' и '-' на месте
               R := (R * 1_103 + 12_345) mod 1_000_003;
               D (I) := Byte (97 + R mod 26);
            end if;
         end loop;
      end if;
   end Make_Decoy;

end Zen_Wire;
