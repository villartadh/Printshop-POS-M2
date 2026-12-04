package ph.printshop.pos;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;

/** Internal wire primitive only. Callers must bind the encoded payload and bearer to
 * the same authenticated pairing before use. No application caller or network permission yet. */
final class SyncHttpsTransport {
    static final int MAX_REQUEST_BYTES=512*1024;
    private static final int TIMEOUT_MS=10000;
    enum LoginProblem {
        TRUST("Could not establish a secure connection. Check the HTTPS address and the desktop certificate trusted by Android."),
        REACHABILITY("Could not reach the desktop. Check that pairing is on and both devices can reach the same test network."),
        REJECTED("Desktop sign-in was rejected. Check the username, password and pairing permissions.");
        final String operatorMessage;
        LoginProblem(String message){operatorMessage=message;}
    }
    static final class LoginFailure extends IOException {
        private static final long serialVersionUID=1L;
        final LoginProblem problem;
        private LoginFailure(LoginProblem problem){super("Synchronization login failed");this.problem=problem;}
    }
    static LoginFailure knownLoginFailure(Throwable problem){
        if(problem instanceof LoginFailure typed)return typed;
        if(problem instanceof javax.net.ssl.SSLException)return new LoginFailure(LoginProblem.TRUST);
        if(problem instanceof java.net.ConnectException||problem instanceof java.net.NoRouteToHostException||
            problem instanceof java.net.UnknownHostException||problem instanceof java.net.SocketTimeoutException)
            return new LoginFailure(LoginProblem.REACHABILITY);
        return null;
    }
    private SyncHttpsTransport(){}
    static byte[] post(SyncOriginPolicy origin,String bearer,byte[] encoded) throws IOException {
        if(origin==null||bearer==null||bearer.length()>4096||!bearer.matches("[A-Za-z0-9._~+/-]+={0,2}")||
            encoded==null||encoded.length==0||encoded.length>MAX_REQUEST_BYTES)
            throw new IllegalArgumentException("Invalid synchronization request");
        return send(origin.batchEndpoint(),bearer,encoded,SyncAckDecoder.MAX_BYTES);
    }
    static byte[] login(SyncOriginPolicy origin,byte[] encoded)throws IOException{
        if(origin==null||encoded==null||encoded.length==0||encoded.length>8192)
            throw new IllegalArgumentException("Invalid synchronization login request");
        return send(origin.loginEndpoint(),null,encoded,16384,null,false,true);
    }
    static byte[] inventory(SyncOriginPolicy origin,String bearer)throws IOException{
        if(origin==null||bearer==null||bearer.length()>2048||!bearer.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+"))
            throw new IllegalArgumentException("Invalid synchronization inventory request");
        return send(origin.inventoryEndpoint(),bearer,null,1024*1024);
    }
    static byte[] customers(SyncOriginPolicy origin,String bearer)throws IOException{
        if(origin==null||bearer==null||bearer.length()>2048||!bearer.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+"))
            throw new IllegalArgumentException("Invalid synchronization customer request");
        return send(origin.customersEndpoint(),bearer,null,1024*1024);
    }
    static byte[] customerReceivable(SyncOriginPolicy origin,String bearer,String customerId)throws IOException{
        if(origin==null||bearer==null||bearer.length()>2048||!bearer.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")||
            customerId==null||!customerId.matches("[A-Za-z0-9_-]{1,200}"))
            throw new IOException("Invalid customer balance request");
        return send(java.net.URI.create(origin.identity()).resolve("/api/sync/customers/"+customerId+"/receivable"),bearer,null,4096);
    }
    static byte[] collectCustomerCash(SyncOriginPolicy origin,String bearer,String customerId,byte[] body)throws IOException{
        if(origin==null||bearer==null||bearer.length()>2048||!bearer.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")||
            customerId==null||!customerId.matches("[A-Za-z0-9_-]{1,200}")||body==null||body.length==0||body.length>4096)
            throw new IOException("Invalid desktop collection request");
        return send(java.net.URI.create(origin.identity()).resolve("/api/customers/"+customerId+"/pay-balance"),bearer,body,4096);
    }
    static byte[] saleReview(SyncOriginPolicy origin,String bearer,byte[] body)throws IOException{
        return send(java.net.URI.create(origin.identity()).resolve("/api/sync/sale-review"),bearer,body,MAX_REQUEST_BYTES);
    }
    static byte[] cancelSale(SyncOriginPolicy origin,String bearer,byte[] body)throws IOException{
        return send(java.net.URI.create(origin.identity()).resolve("/api/financial-requests/cancel"),bearer,body,4096);
    }
    static byte[] createCustomer(SyncOriginPolicy origin,String bearer,byte[] body)throws IOException{
        if(origin==null||bearer==null||!bearer.matches("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+")||bearer.length()>2048||body==null||body.length>4096||body.length==0)
            throw new IllegalArgumentException("Invalid customer creation request");
        return send(origin.customersEndpoint(),bearer,body,4096,null,true);
    }
    private static byte[] send(java.net.URI endpoint,String bearer,byte[] encoded,int maxResponse)throws IOException{
        return send(endpoint,bearer,encoded,maxResponse,null,false);
    }
    static byte[] hostedPilot(String outer,String device,String id,Integer value)throws IOException{
        if(outer==null||!outer.matches("[A-Za-z0-9._~+/\\-]{1,4096}={0,2}")||device==null||!device.matches("[0-9a-f]{64}")||
            !HostedPilotProtocol.validId(id)||value!=null&&(value<1||value>100))throw new IllegalArgumentException("Invalid hosted pilot input");
        String uri=HostedPilotProtocol.ORIGIN+"/api/pilot/device-probe"+(value==null?"?id="+id:"");
        byte[] body=value==null?null:("{\"id\":\""+id+"\",\"value\":"+value+"}").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return send(java.net.URI.create(uri),device,body,2048,outer,value!=null);
    }
    private static byte[] send(java.net.URI endpoint,String bearer,byte[] encoded,int maxResponse,String outer,boolean allowCreated)throws IOException{
        return send(endpoint,bearer,encoded,maxResponse,outer,allowCreated,false);
    }
    private static byte[] send(java.net.URI endpoint,String bearer,byte[] encoded,int maxResponse,String outer,boolean allowCreated,boolean pairingLogin)throws IOException{
        byte[] request=encoded==null?null:encoded.clone();
        HttpsURLConnection connection=null;
        try {
            connection=(HttpsURLConnection)endpoint.toURL().openConnection(java.net.Proxy.NO_PROXY);
            // Default platform TLS and hostname verification; never install a custom trust manager.
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setUseCaches(false);
            connection.setRequestMethod(request==null?"GET":"POST");
            if(request!=null){
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(request.length);
                connection.setRequestProperty("Content-Type","application/json; charset=utf-8");
            }
            if(bearer!=null)connection.setRequestProperty("Authorization","Bearer "+bearer);
            if(outer!=null)connection.setRequestProperty("OAI-Sites-Authorization","Bearer "+outer);
            connection.setRequestProperty("Accept","application/json");
            connection.setRequestProperty("Accept-Encoding","identity");
            if(request!=null)try(OutputStream out=connection.getOutputStream()){out.write(request);}
            int status=connection.getResponseCode();
            if(pairingLogin&&(status==401||status==403))throw new LoginFailure(LoginProblem.REJECTED);
            if(status!=200&&!(allowCreated&&status==201))throw failure();
            String type=connection.getContentType();
            if(type==null||!type.toLowerCase(Locale.ROOT).matches("application/json(?:\\s*;\\s*charset\\s*=\\s*(?:utf-8|\"utf-8\"))?"))throw failure();
            String encoding=connection.getContentEncoding();
            if(encoding!=null&&!"identity".equalsIgnoreCase(encoding))throw failure();
            long length=connection.getContentLengthLong();
            if(length==0||length>maxResponse)throw failure();
            try(InputStream in=connection.getInputStream()){return readBounded(in,length,maxResponse);}
        }catch(IOException|RuntimeException e){
            // Only pass fixed categories for an explicit login. Never pass a URL, raw cause or response body.
            if(pairingLogin){
                LoginFailure known=knownLoginFailure(e);
                if(known!=null)throw known;
            }
            throw failure();
        }finally{
            if(request!=null)java.util.Arrays.fill(request,(byte)0);
            if(connection!=null)connection.disconnect();
        }
    }
    static byte[] readBounded(InputStream in,long declared) throws IOException {
        return readBounded(in,declared,SyncAckDecoder.MAX_BYTES);
    }
    private static byte[] readBounded(InputStream in,long declared,int limit)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        byte[] buffer=new byte[8192];
        long start=System.nanoTime();
        while(true){
            if(System.nanoTime()-start>TIMEOUT_MS*1000000L)throw failure();
            int n=in.read(buffer);
            if(n<0)break;
            if(n==0||n>limit-out.size())throw failure();
            out.write(buffer,0,n);
        }
        if(out.size()==0||(declared>=0&&declared!=out.size()))throw failure();
        return out.toByteArray();
    }
    private static IOException failure(){return new IOException("Synchronization transport failed");}
}
