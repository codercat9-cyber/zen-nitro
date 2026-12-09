with System;
with Zen_Types; use Zen_Types;
package Zen_Main with SPARK_Mode => Off is
   function Main (Argc : C_Int; Argv : System.Address) return C_Int
     with Export, Convention => C, External_Name => "main";
end Zen_Main;
