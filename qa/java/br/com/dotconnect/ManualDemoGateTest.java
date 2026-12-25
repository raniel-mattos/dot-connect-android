package br.com.dotconnect;
public final class ManualDemoGateTest {
    private static void require(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    public static void main(String[] ignored){
        ManualDemoGate gate=new ManualDemoGate(1000L);
        final int[] applied={0};
        ManualDemoGate.Action action=op->{applied[0]+=op;return true;};
        require(gate.authorize(1,0,1000,true,action),"heartbeat");
        require(gate.authorize(2,1,1100,true,action),"increment");
        require(gate.authorize(3,2,1200,true,action),"decrement");
        require(gate.authorize(4,3,1300,true,action),"toggle");
        require(applied[0]==6,"only three allowed actions");
        require(!gate.authorize(4,1,1400,true,action),"replay");
        require(!gate.authorize(5,1,1500,true,action),"fail closed after replay");
        gate=new ManualDemoGate(0);require(!gate.authorize(1,4,0,true,action),"unknown operation");
        gate=new ManualDemoGate(0);require(!gate.authorize(1,1,0,false,action),"invisible/locked");
        gate=new ManualDemoGate(0);require(!gate.authorize(1,1,ManualDemoGate.MAX_MS,true,action),"expired");
        gate=new ManualDemoGate(0);gate.stop();require(!gate.authorize(1,1,0,true,action),"revoked");
        gate=new ManualDemoGate(0);require(gate.authorize(1,1,0,true,action),"first");
        require(!gate.authorize(2,1,99,true,action),"rate exceeded");
        gate=new ManualDemoGate(0);require(!gate.authorize(1,1,0,true,op->false),"node invalid");
        require(!gate.active(1),"node invalid revokes session");
        System.out.println("PASS: ações próprias, replay, prazo, taxa, foco, revogação e falha de nó");
    }
}
