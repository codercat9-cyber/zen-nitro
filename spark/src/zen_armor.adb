--  Copyright (C) 2026 Zen Nitro. GPL-3.0.

with System;                  use System;
with System.Storage_Elements; use System.Storage_Elements;
with Interfaces;              use Interfaces;
with Zen_Abi;

package body Zen_Armor with SPARK_Mode => Off is

   package K renames Zen_Abi;

   function C_Sigaction (Sig : C_Int; Act, Old : Address) return C_Int
     with Import, Convention => C, External_Name => "sigaction";
   function C_Getrlimit (Res : C_Int; Lim : Address) return C_Int
     with Import, Convention => C, External_Name => "getrlimit";
   function C_Setrlimit (Res : C_Int; Lim : Address) return C_Int
     with Import, Convention => C, External_Name => "setrlimit";

   Count : C_Int := 0 with Volatile;
   Last  : C_Int := -1 with Volatile;
   Files : C_Int := 0;
   Done  : C_Int := -1;

   procedure On_Sigsys (Sig : C_Int; Info : Address; Uc : Address)
     with Convention => C;

   --  Три записи в память и возврат: обработчик сигнала не должен делать
   --  больше. Регистр результата берётся по смещению из заголовков цели
   --  (arm64 x0 = 0xb8, x86_64 RAX = 0x90, arm r0 = 0x20).
   procedure On_Sigsys (Sig : C_Int; Info : Address; Uc : Address) is
      pragma Unreferenced (Sig);
   begin
      if Uc /= Null_Address then
         pragma Warnings (Off, "condition is always");
         if K.Reg_Bytes = 8 then
            declare
               R : Unsigned_64 with Import, Volatile, Address => Uc + Storage_Offset (K.Uc_R0);
            begin
               R := Unsigned_64'Last - Unsigned_64 (K.ENOSYS) + 1;
            end;
         else
            declare
               R : Unsigned_32 with Import, Volatile, Address => Uc + Storage_Offset (K.Uc_R0);
            begin
               R := Unsigned_32'Last - Unsigned_32 (K.ENOSYS) + 1;
            end;
         end if;
         pragma Warnings (On, "condition is always");
      end if;
      if Info /= Null_Address then
         declare
            N : C_Int with Import, Volatile, Address => Info + Storage_Offset (K.Si_Syscall);
         begin
            Last := N;
         end;
      end if;
      Count := Count + 1;
   end On_Sigsys;

   procedure Put (B : in out Bytes; Off, Size : Natural; V : Unsigned_64) is
   begin
      for I in 0 .. Size - 1 loop
         B (Off + I) := Byte (Shift_Right (V, 8 * I) and 16#FF#);
      end loop;
   end Put;

   function Get (B : Bytes; Off, Size : Natural) return Unsigned_64 is
      V : Unsigned_64 := 0;
   begin
      for I in reverse 0 .. Size - 1 loop
         V := Shift_Left (V, 8) or Unsigned_64 (B (Off + I));
      end loop;
      return V;
   end Get;

   function Set_Handler (Sig : Integer; Handler : Address; Flags : Integer) return Boolean is
      Sa : Bytes (0 .. 255) := (others => 0);
   begin
      Put (Sa, K.Sa_Handler, K.Ptr_Size, Unsigned_64 (To_Integer (Handler)));
      Put (Sa, K.Sa_Flags, K.Sa_Flags_Size, Unsigned_64 (Flags));
      return C_Sigaction (C_Int (Sig), Sa'Address, Null_Address) = 0;
   end Set_Handler;

   function Install return C_Int is
      Bits : C_Int := 0;
      Lim  : Bytes (0 .. 31) := (others => 0);
   begin
      if Done >= 0 then
         return Done;
      end if;
      if Set_Handler (K.SIGSYS, On_Sigsys'Address,
                      K.SA_SIGINFO + K.SA_ONSTACK + K.SA_RESTART)
      then
         Bits := Bits + 1;
      end if;
      --  SIG_IGN = 1
      if Set_Handler (K.SIGPIPE, To_Address (1), 0) then
         Bits := Bits + 2;
      end if;
      if C_Getrlimit (K.RLIMIT_NOFILE, Lim'Address) = 0 then
         declare
            Cur : constant Unsigned_64 := Get (Lim, 0, K.Rlim_Field);
            Max : constant Unsigned_64 := Get (Lim, K.Rlim_Field, K.Rlim_Field);
         begin
            Files := C_Int (Unsigned_64'Min (Cur, 2 ** 30));
            if Cur < Max then
               Put (Lim, 0, K.Rlim_Field, Max);
               if C_Setrlimit (K.RLIMIT_NOFILE, Lim'Address) = 0 then
                  Files := C_Int (Unsigned_64'Min (Max, 2 ** 30));
                  Bits := Bits + 4;
               end if;
            end if;
         end;
      end if;
      Done := Bits;
      return Bits;
   end Install;

   function Sigsys_Count return C_Int is (Count);
   function Last_Syscall return C_Int is (Last);
   function File_Limit return C_Int is (Files);

end Zen_Armor;
