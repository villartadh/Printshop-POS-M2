package ph.printshop.pos;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.time.Instant;
import java.util.UUID;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/** Installed emulator acceptance against a disposable desktop server.
 * Test-process trust is scoped to the supplied ephemeral certificate;
 * platform hostname verification and application source are unchanged. */
final class NativeDesktopSyncSmoke {
    static String verify(android.app.Instrumentation test,Bundle args)throws Exception {
        String originText=args.getString("sync_origin"), id=args.getString("sync_item");
        require(originText!=null&&originText.matches("https://127\\.0\\.0\\.1:[0-9]+"),"loopback required");
        require(id!=null&&!id.isEmpty(),"fixture item required");
        var cert=CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(
            android.util.Base64.decode(args.getString("sync_cert"),android.util.Base64.DEFAULT)));
        KeyStore keys=KeyStore.getInstance(KeyStore.getDefaultType());keys.load(null,null);keys.setCertificateEntry("fixture",cert);
        var tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());tm.init(keys);
        var tls=SSLContext.getInstance("TLS");tls.init(null,tm.getTrustManagers(),null);
        var previous=HttpsURLConnection.getDefaultSSLSocketFactory();
        HttpsURLConnection.setDefaultSSLSocketFactory(tls.getSocketFactory());
        try{
            String phase=args.getString("collection_restart_phase");
            if(phase!=null)return verifyRestartCollection(test,args,phase);
            try(SQLiteDatabase db=SQLiteDatabase.create(null)){
            db.beginTransaction();
            try{SyncOutboxSchema.install(db);SyncOutboxSchema.installConflictJournal(db);SyncOutboxSchema.installConflictClosures(db);db.setTransactionSuccessful();}
            finally{db.endTransaction();}
            var origin=SyncOriginPolicy.parse(originText);
            var session=SyncLoginExchange.login(origin,args.getString("sync_user"),args.getString("sync_password"),
                UUID.randomUUID().toString(),"Synthetic installed Android",Instant::now);
            var active=new SyncOutboxStore.ActiveSession();active.replace(session);
            var store=new SyncOutboxStore(db);
            require(quantity(active,id)==2000,"initial desktop stock mismatch");
            var read=SyncSessionExchange.inventory(active,Instant::now,SyncHttpsTransport::inventory);
            var snapshot=read.current(Instant.now());int index=-1;
            for(int i=0;i<snapshot.items.size();i++)if(snapshot.items.get(i).id.equals(id))index=i;
            var draft=read.review(index,"1.25","Synthetic installed Android stock adjustment",Instant.now());
            store.enqueueReviewed(active,draft,Instant::now);
            var review=store.recovery(active,Instant::now);
            try{
                store.synchronizeReviewed(active,review,Instant::now,(o,b,p)->{
                    byte[] reply=SyncHttpsTransport.post(o,b,p);
                    require(reply.length>0,"empty desktop acknowledgment");
                    throw new IOException("Synthetic lost response");
                });
                throw new AssertionError("lost response accepted");
            }catch(IOException expected){}
            require(quantity(active,id)==2125,"desktop commit missing after response loss");
            require(store.pending(session,Instant.now()).size()==1,"request lost from SQLite");
            require(store.synchronizeReviewed(active,store.recovery(active,Instant::now),Instant::now,SyncHttpsTransport::post)==1,"retry not acknowledged");
            require(store.pending(session,Instant.now()).isEmpty(),"acknowledged request still pending");
            require(quantity(active,id)==2125,"duplicate stock adjustment");
            try(Cursor c=db.rawQuery("SELECT state,version FROM native_sync_outbox WHERE mutation_id=?",new String[]{draft.row.identity.id})){
                require(c.moveToFirst()&&"acknowledged".equals(c.getString(0))&&c.getInt(1)==2&&!c.moveToNext(),"durable acknowledgment missing");
            }
            verifyOperator(test,args,active,store,id);
            verifyAndroidCollection(test,args);
            active.replace(null);
            try{
                store.synchronize(active,Instant::now,(o,b,p)->{throw new AssertionError("logged-out session transmitted");});
                throw new AssertionError("logged-out session accepted");
            }catch(IllegalArgumentException expected){}
            }
            return null;
        }finally{HttpsURLConnection.setDefaultSSLSocketFactory(previous);}
    }
    private static String verifyRestartCollection(android.app.Instrumentation test,Bundle args,String phase)throws Exception{
        boolean prepare="prepare".equals(phase);
        require(prepare||"recover".equals(phase),"unknown collection restart phase");
        var intent=new android.content.Intent(android.content.Intent.ACTION_MAIN);
        intent.setClassName(test.getTargetContext().getPackageName(),SyncPairingActivity.class.getName());
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        String customer=args.getString("sync_customer_a");
        var requestDigest=new java.util.concurrent.atomic.AtomicReference<String>();
        var screen=test.startActivitySync(intent);
        try{
            pair(test,screen,args);
            if(prepare){
                selectCollectionCustomer(test,screen,customer);
                awaitCustomerBalance(test,screen,"Outstanding on desktop: PHP 4.00");
                field(test,screen,R.id.desktop_collection_amount,"0.75");
                click(test,screen,R.id.desktop_collection_review);
                awaitCollection(test,screen,"Record PHP 0.75 cash");
            }else{
                awaitCollection(test,screen,"Saved payment · PHP 0.75");
            }
            var paired=(SyncPairingActivity)screen;
            main(test,()->paired.desktopCollection.submitTransport=(origin,bearer,id,body)->{
                require(customer.equals(id),"restarted collection changed customer");
                byte[] response=SyncHttpsTransport.collectCustomerCash(origin,bearer,id,body);
                try{
                    var ack=new org.json.JSONObject(new String(response,java.nio.charset.StandardCharsets.UTF_8));
                    require(ack.getBoolean("duplicate")==!prepare&&ack.getDouble("outstandingBalance")==3.25,
                        "unexpected historical collection acknowledgment");
                }catch(org.json.JSONException ex){throw new AssertionError(ex);}
                require(requestDigest.compareAndSet(null,digest(body)),"unexpected repeated collection transmission");
                if(prepare)throw new IOException("Synthetic loss before full process restart");
                return response;
            });
            click(test,screen,R.id.desktop_collection_confirm);
            awaitCollection(test,screen,prepare?"Payment unconfirmed":"Desktop payment confirmed");
            if(!prepare){
                selectCollectionCustomer(test,screen,customer);
                awaitCustomerBalance(test,screen,"Outstanding on desktop: PHP 2.75");
            }
            require(requestDigest.get()!=null,"restart phase did not reach desktop");
            String documentDigest=verifyDocumentReplay(test,screen,prepare);
            return digest((requestDigest.get()+documentDigest).getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        }finally{main(test,screen::finish);test.waitForIdleSync();}
    }

    private static void reviewDocument(android.app.Instrumentation test,android.app.Activity screen){
        field(test,screen,R.id.desktop_sku,"PAIR-DOC");
        field(test,screen,R.id.desktop_quantity,"2");
        field(test,screen,R.id.desktop_cash,"20");
        click(test,screen,R.id.desktop_sale_review);
        awaitSaleText(test,screen,"Choose a paper size");
        main(test,()->{
            android.view.View color=screen.getWindow().getDecorView().findViewWithTag("document:A4:color");
            require(color!=null&&color.performClick(),"A4 color choice unavailable");
        });
        awaitSaleText(test,screen,"Total PHP 14.5");
        awaitSaleText(test,screen,"A4 · Colored");
    }

    private static String verifyDocumentReplay(android.app.Instrumentation test,android.app.Activity screen,boolean prepare){
        if(prepare){
            reviewDocument(test,screen);
        }else{
            awaitSaleText(test,screen,"A4 · Colored");
            require(readText(test,screen,R.id.desktop_sale_send).startsWith("Retry"),"document sale was not restored");
        }
        var sentDigest=new java.util.concurrent.atomic.AtomicReference<String>();
        var paired=(SyncPairingActivity)screen;
        main(test,()->paired.desktopSale.submitTransport=(origin,bearer,body)->{
            byte[] response=SyncHttpsTransport.post(origin,bearer,body);
            assertSaleResult(body,response,prepare?"applied":"duplicate");
            require(sentDigest.compareAndSet(null,digest(body)),"unexpected extra document sale transmission");
            if(prepare)throw new IOException("Synthetic loss of document sale confirmation");
            return response;
        });
        click(test,screen,R.id.desktop_sale_send);
        awaitSaleText(test,screen,prepare?"Sale unconfirmed":"Desktop sale confirmed");
        require(sentDigest.get()!=null,"document sale did not reach the desktop");
        return sentDigest.get();
    }

    private static String digest(byte[] body){
        try{
            var digest=java.security.MessageDigest.getInstance("SHA-256").digest(body);
            var result=new StringBuilder(64);
            for(byte b:digest)result.append(Integer.toHexString(0x100|(b&255)).substring(1));
            return result.toString();
        }catch(java.security.NoSuchAlgorithmException ex){throw new AssertionError(ex);}
    }

    private static void verifyAndroidCollection(android.app.Instrumentation test,Bundle args)throws Exception{
        var intent=new android.content.Intent(android.content.Intent.ACTION_MAIN);
        intent.setClassName(test.getTargetContext().getPackageName(),SyncPairingActivity.class.getName());
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        String customer=args.getString("sync_customer_a");
        var original=new java.util.concurrent.atomic.AtomicReference<byte[]>();
        var first=test.startActivitySync(intent);
        try{
            pair(test,first,args);
            selectCollectionCustomer(test,first,customer);
            awaitCustomerBalance(test,first,"Outstanding on desktop: PHP 7.50");
            field(test,first,R.id.desktop_collection_amount,"1.25");
            click(test,first,R.id.desktop_collection_review);
            awaitCollection(test,first,"Record PHP 1.25 cash");
            var paired=(SyncPairingActivity)first;
            main(test,()->paired.desktopCollection.submitTransport=(origin,bearer,id,body)->{
                require(customer.equals(id),"collection changed selected customer");
                byte[] reply=SyncHttpsTransport.collectCustomerCash(origin,bearer,id,body);
                try{
                    var ack=new org.json.JSONObject(new String(reply,java.nio.charset.StandardCharsets.UTF_8));
                    require(!ack.getBoolean("duplicate")&&ack.getDouble("outstandingBalance")==6.25,"first collection not recorded");
                }catch(org.json.JSONException ex){throw new AssertionError(ex);}
                require(original.compareAndSet(null,body.clone()),"first collection submitted more than once");
                throw new IOException("Synthetic collection confirmation loss");
            });
            click(test,first,R.id.desktop_collection_confirm);
            awaitCollection(test,first,"Payment unconfirmed");
        }finally{main(test,first::finish);}
        test.waitForIdleSync();
        var reopened=test.startActivitySync(intent);
        try{
            pair(test,reopened,args);
            require(first!=reopened,"collection screen was not reopened");
            awaitCollection(test,reopened,"Saved payment · PHP 1.25");
            var paired=(SyncPairingActivity)reopened;
            main(test,()->paired.desktopCollection.submitTransport=(origin,bearer,id,body)->{
                require(customer.equals(id)&&java.util.Arrays.equals(original.get(),body),"collection retry changed request");
                byte[] reply=SyncHttpsTransport.collectCustomerCash(origin,bearer,id,body);
                try{
                    var ack=new org.json.JSONObject(new String(reply,java.nio.charset.StandardCharsets.UTF_8));
                    require(ack.getBoolean("duplicate")&&ack.getDouble("outstandingBalance")==6.25,"retry changed the desktop balance");
                }catch(org.json.JSONException ex){throw new AssertionError(ex);}
                return reply;
            });
            click(test,reopened,R.id.desktop_collection_confirm);
            awaitCollection(test,reopened,"Desktop payment confirmed");
            selectCollectionCustomer(test,reopened,customer);
            awaitCustomerBalance(test,reopened,"Outstanding on desktop: PHP 6.25");
        }finally{main(test,reopened::finish);}
        test.waitForIdleSync();
    }

    private static void selectCollectionCustomer(android.app.Instrumentation test,android.app.Activity screen,String id){
        click(test,screen,R.id.sync_customer_load);
        awaitStatus(test,screen,"Desktop customer directory · read only");
        for(int i=0;i<10;i++){
            if(readText(test,screen,R.id.sync_customer_details).contains("Server ID: "+id+"\n")){
                click(test,screen,R.id.sync_customer_balance);
                return;
            }
            click(test,screen,R.id.sync_customer_next);
        }
        throw new AssertionError("payment test customer not found");
    }

    private static void awaitCollection(android.app.Instrumentation test,android.app.Activity screen,String expected){
        long deadline=android.os.SystemClock.elapsedRealtime()+15000;
        do{
            if(readText(test,screen,R.id.desktop_collection_summary).contains(expected))return;
            android.os.SystemClock.sleep(50);
        }while(android.os.SystemClock.elapsedRealtime()<deadline);
        throw new AssertionError("desktop payment did not reach "+expected);
    }

    private static void pair(android.app.Instrumentation test,android.app.Activity screen,Bundle args)throws Exception{
        test.waitForIdleSync();
        field(test,screen,R.id.sync_origin,args.getString("sync_origin"));
        field(test,screen,R.id.sync_username,args.getString("sync_user"));
        field(test,screen,R.id.sync_password,args.getString("sync_password"));
        click(test,screen,R.id.sync_review);
        awaitStatus(test,screen,"Verify desktop address: "+SyncOriginPolicy.parse(args.getString("sync_origin")).identity());
        click(test,screen,R.id.sync_confirm);
        awaitStatus(test,screen,"Connected — inventory not loaded");
        main(test,()->require(((android.widget.EditText)screen.findViewById(R.id.sync_password)).length()==0,"password retained"));
    }
    private static void assertSaleResult(byte[] request,byte[] reply,String expected){
        try{
            var sent=new org.json.JSONObject(new String(request,java.nio.charset.StandardCharsets.UTF_8)).getJSONArray("mutations");
            var results=new org.json.JSONObject(new String(reply,java.nio.charset.StandardCharsets.UTF_8)).getJSONArray("results");
            require(sent.length()==1&&results.length()==1,"expected one paired sale result");
            var result=results.getJSONObject(0);
            require(sent.getJSONObject(0).getString("clientMutationId").equals(result.getString("clientMutationId")),
                "desktop acknowledged a different sale request");
            require(expected.equals(result.getString("status")),"expected paired sale status: "+expected);
        }catch(org.json.JSONException ex){throw new AssertionError("malformed paired sale result",ex);}
    }
    private static void submitWithoutConfirmation(android.app.Instrumentation test,android.app.Activity screen,Bundle args,
        java.util.concurrent.atomic.AtomicReference<byte[]> firstRequest)throws Exception{
        field(test,screen,R.id.desktop_sku,"PAIR-PRINT");
        field(test,screen,R.id.desktop_quantity,"2");
        field(test,screen,R.id.desktop_customer,args.getString("sync_customer_a"));
        field(test,screen,R.id.desktop_cash,"7.50");
        click(test,screen,R.id.desktop_sale_review);
        awaitSaleText(test,screen,"Balance PHP 12.5");
        var paired=(SyncPairingActivity)screen;
        // The real desktop commits the request. Discard the first reply at the device boundary.
        main(test,()->paired.desktopSale.submitTransport=(origin,bearer,body)->{
            byte[] reply=SyncHttpsTransport.post(origin,bearer,body);
            assertSaleResult(body,reply,"applied");
            require(firstRequest.compareAndSet(null,body.clone()),"first screen submitted more than once");
            throw new IOException("synthetic lost confirmation");
        });
        click(test,screen,R.id.desktop_sale_send);
        awaitSaleText(test,screen,"Sale unconfirmed");
        require(firstRequest.get()!=null,"desktop did not respond before the simulated confirmation loss");
    }

    /** Test-only desktop collections control, not an Android collection UI. */
    private static void collectDuringRecovery(SyncOutboxStore.ActiveSession observer,String customer,
        String reference,boolean duplicate)throws Exception{
        require(customer!=null&&customer.matches("[A-Za-z0-9_-]{1,200}"),"invalid synthetic customer");
        var session=observer.get();
        long epoch=observer.epoch();
        byte[] body=new org.json.JSONObject().put("amount",5).put("clientMutationId",reference)
            .toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] reply=SyncSessionExchange.cashierExchange(observer,session,epoch,body,(origin,bearer,encoded)->{
            // Same disposable HTTPS origin and ephemeral test trust as paired checkout.
            var endpoint=java.net.URI.create(origin.identity()).resolve("/api/customers/"+customer+"/pay-balance");
            var connection=(HttpsURLConnection)endpoint.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(5000);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Authorization","Bearer "+bearer);
            connection.setRequestProperty("Content-Type","application/json");
            connection.setDoOutput(true);
            try{
                try(var out=connection.getOutputStream()){out.write(encoded);}
                require(connection.getResponseCode()==200,"desktop collection rejected");
                try(var in=connection.getInputStream();var out=new java.io.ByteArrayOutputStream()){
                    var bytes=new byte[512];
                    for(int count;(count=in.read(bytes))!=-1;){
                        require(out.size()+count<=4096,"desktop collection response too large");
                        out.write(bytes,0,count);
                    }
                    return out.toByteArray();
                }
            }finally{connection.disconnect();}
        });
        var result=new org.json.JSONObject(new String(reply,java.nio.charset.StandardCharsets.UTF_8));
        require(result.getString("id").equals(customer)&&result.getString("clientMutationId").equals(reference),
            "desktop collection reference mismatch");
        require(result.getBoolean("duplicate")==duplicate&&result.getDouble("amount")==5.0&&
            result.getDouble("outstandingBalance")==7.5,"desktop collection or replay state mismatch");
    }

    /** Exercise production widgets and storage. Discard only the test sale's first server response. */
    private static void verifyOperator(android.app.Instrumentation test,Bundle args,SyncOutboxStore.ActiveSession observer,SyncOutboxStore observerStore,String id)throws Exception{
        var intent=new android.content.Intent(android.content.Intent.ACTION_MAIN);
        intent.setClassName(test.getTargetContext().getPackageName(),SyncPairingActivity.class.getName());
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        var firstRequest=new java.util.concurrent.atomic.AtomicReference<byte[]>();
        android.app.Activity beforeRestart=test.startActivitySync(intent);
        try{
            field(test,beforeRestart,R.id.sync_origin,args.getString("sync_origin"));
            field(test,beforeRestart,R.id.sync_username,args.getString("sync_user"));
            field(test,beforeRestart,R.id.sync_password,args.getString("sync_password")+"-incorrect");
            click(test,beforeRestart,R.id.sync_review);
            click(test,beforeRestart,R.id.sync_confirm);
            awaitStatus(test,beforeRestart,"Desktop sign-in was rejected. Check the username, password and pairing permissions.");
            main(test,()->require(((android.widget.EditText)beforeRestart.findViewById(R.id.sync_password)).length()==0,"failed login retained password"));
            pair(test,beforeRestart,args);
            reviewDocument(test,beforeRestart);
            click(test,beforeRestart,R.id.desktop_sale_review);
            submitWithoutConfirmation(test,beforeRestart,args,firstRequest);
        }finally{main(test,beforeRestart::finish);}
        test.waitForIdleSync();
        final String collectionReference=UUID.randomUUID().toString();
        collectDuringRecovery(observer,args.getString("sync_customer_a"),collectionReference,false);

        android.app.Activity screen=test.startActivitySync(intent);
        final String note="Synthetic operator UI adjustment";
        try{
            pair(test,screen,args);
            require(screen!=beforeRestart,"pairing activity was reused instead of reopened");
            awaitSaleText(test,screen,"Balance PHP 12.5");
            require(readText(test,screen,R.id.desktop_sale_send).startsWith("Retry"),"saved sale missing after reopening");
            var paired=(SyncPairingActivity)screen;
            main(test,()->paired.desktopSale.submitTransport=(origin,bearer,body)->{
                require(java.util.Arrays.equals(firstRequest.get(),body),"reopened screen changed the reviewed sale request");
                byte[] reply=SyncHttpsTransport.post(origin,bearer,body);
                assertSaleResult(body,reply,"duplicate");
                return reply;
            });
            click(test,screen,R.id.desktop_sale_send);
            awaitSaleText(test,screen,"Desktop sale confirmed");
            collectDuringRecovery(observer,args.getString("sync_customer_a"),collectionReference,true);
            main(test,()->require(screen.findViewById(R.id.desktop_sale_send).getVisibility()==android.view.View.GONE,
                "confirmed sale still offered for retry"));
            // Only eight sheets remain. A reviewed nine-sheet sale must reject without
            // touching the ledger, and cancellation must reopen the panel for new sales.
            main(test,()->paired.desktopSale.submitTransport=SyncHttpsTransport::post);
            field(test,screen,R.id.desktop_sku,"PAIR-PRINT");
            field(test,screen,R.id.desktop_quantity,"9");
            field(test,screen,R.id.desktop_cash,"90");
            click(test,screen,R.id.desktop_sale_review);
            awaitSaleText(test,screen,"Total PHP 90");
            click(test,screen,R.id.desktop_sale_send);
            awaitSaleText(test,screen,"Desktop rejected the sale");
            click(test,screen,R.id.desktop_sale_resolve);
            field(test,screen,R.id.desktop_sale_cancel_reason,"Synthetic rejection reviewed; no funds moved");
            click(test,screen,R.id.desktop_sale_cancel_confirm);
            awaitSaleText(test,screen,"Unrecorded sale cancelled on desktop");
            main(test,()->require(screen.findViewById(R.id.desktop_sale_review).isEnabled()&&
                screen.findViewById(R.id.desktop_sale_send).getVisibility()==android.view.View.GONE,"cashier remained blocked after cancellation"));
            click(test,screen,R.id.sync_customer_load);
            awaitStatus(test,screen,"Desktop customer directory · read only");
            String first=readText(test,screen,R.id.sync_customer_details);
            click(test,screen,R.id.sync_customer_next);
            String second=readText(test,screen,R.id.sync_customer_details);
            String a="Synthetic HTTPS Customer A\nServer ID: "+args.getString("sync_customer_a");
            String b="Synthetic HTTPS Customer B\nServer ID: "+args.getString("sync_customer_b");
            require((first.startsWith(a)&&second.startsWith(b))||(first.startsWith(b)&&second.startsWith(a)),"customer identity or navigation mismatch");
            require(first.endsWith("1 / 2")&&second.endsWith("2 / 2"),"customer directory bounds incorrect");
            main(test,()->require(screen.findViewById(R.id.sync_customer_next).getVisibility()==android.view.View.GONE,"customer next visible at final row"));
            click(test,screen,R.id.sync_customer_previous);
            require(first.equals(readText(test,screen,R.id.sync_customer_details)),"customer previous did not restore first");
            // Request one selected financial balance explicitly; changing customer clears it.
            if(!first.startsWith(a))click(test,screen,R.id.sync_customer_next);
            click(test,screen,R.id.sync_customer_balance);
            awaitCustomerBalance(test,screen,"Outstanding on desktop: PHP 7.50");
            if(first.startsWith(a))click(test,screen,R.id.sync_customer_next);
            else click(test,screen,R.id.sync_customer_previous);
            require(readText(test,screen,R.id.sync_customer_balance_details).isEmpty(),"previous customer's balance remained visible");
            click(test,screen,R.id.sync_customer_balance);
            awaitCustomerBalance(test,screen,"Outstanding on desktop: PHP 0.00");
            // First ordinary operator creation; no injected transport.
            click(test,screen,R.id.sync_customer_create);
            field(test,screen,R.id.sync_customer_name,"Synthetic Android customer creation");
            click(test,screen,R.id.sync_customer_review);
            click(test,screen,R.id.sync_customer_send);
            awaitStatus(test,screen,"Customer created on desktop. Load customers to see the shared directory.");
            var observed=SyncSessionExchange.customers(observer,Instant::now,SyncHttpsTransport::customers).current(Instant.now()).rows;
            require(observed.stream().filter(c->c.name.equals("Synthetic Android customer creation")).count()==1,"operator customer creation missing");
            // Simulate loss of response after commit, then recover same durable request via UI.
            var pending=new SyncCustomerPending(test.getTargetContext());
            var saved=SyncCustomerRequest.review("Synthetic Android recovered customer");
            var session=observer.get();pending.save(session,saved);
            String original=SyncSessionExchange.createCustomer(observer,session,observer.epoch(),Instant::now,saved,SyncHttpsTransport::createCustomer);
            require(new SyncCustomerPending(test.getTargetContext()).read(session).id.equals(saved.id),"durable request missing");
            click(test,screen,R.id.sync_customer_create);
            require(readText(test,screen,R.id.sync_customer_review_text).contains("Unfinished request"),"saved customer not presented for review");
            click(test,screen,R.id.sync_customer_send);
            awaitStatus(test,screen,"Customer created on desktop. Load customers to see the shared directory.");
            require(pending.read(session)==null,"confirmed request not cleared");
            observed=SyncSessionExchange.customers(observer,Instant::now,SyncHttpsTransport::customers).current(Instant.now()).rows;
            require(observed.stream().filter(c->c.name.equals(saved.name)&&c.id.equals(original)).count()==1,"customer replay identity changed");
            click(test,screen,R.id.sync_inventory_load);
            awaitStatus(test,screen,"Desktop inventory loaded — review a stock change below");
            boolean found=false;
            for(int i=0;i<1000;i++){
                String details=readText(test,screen,R.id.sync_inventory_details);
                if(details.contains("\nID: "+id+"\n")){
                    require(details.contains("On hand: 21.25 sheet"),"operator read wrong desktop quantity");
                    found=true;break;
                }
                var next=new java.util.concurrent.atomic.AtomicBoolean();
                main(test,()->next.set(screen.findViewById(R.id.sync_inventory_next).isEnabled()));
                if(!next.get())break;
                click(test,screen,R.id.sync_inventory_next);
            }
            require(found,"operator fixture not found");
            main(test,()->require(screen.findViewById(R.id.sync_customer_details).getVisibility()==android.view.View.GONE,"customer details retained during inventory"));
            field(test,screen,R.id.sync_adjustment_delta,"0.75");
            field(test,screen,R.id.sync_adjustment_reason,note);
            click(test,screen,R.id.sync_adjustment_review);
            awaitStatus(test,screen,"Review the stock change before saving.");
            require(readText(test,screen,R.id.sync_adjustment_details).contains("0.75 sheet"),"review amount absent");
            click(test,screen,R.id.sync_adjustment_cancel);
            require(quantity(observer,id)==2125,"cancel adjusted desktop stock");
            require(uiRows(test,id,note,"pending")==0,"cancel left a pending row");
            field(test,screen,R.id.sync_adjustment_delta,"0.75");
            field(test,screen,R.id.sync_adjustment_reason,note);
            click(test,screen,R.id.sync_adjustment_review);
            click(test,screen,R.id.sync_adjustment_confirm);
            awaitStatus(test,screen,"Stock change saved on this device — not sent to desktop.");
            require(uiRows(test,id,note,"pending")==1,"local pending row missing");
            require(quantity(observer,id)==2125,"save sent desktop stock without consent");
            click(test,screen,R.id.sync_recovery_load);
            awaitStatus(test,screen,"Review the waiting changes. Changes needing attention will not be sent.");
            require(readText(test,screen,R.id.sync_recovery_details).contains(note),"pending review missing");
            click(test,screen,R.id.sync_recovery_send);
            awaitStatus(test,screen,"Desktop response recorded. Review unfinished changes again.");
            require(quantity(observer,id)==2200,"operator send did not update desktop");
            require(uiRows(test,id,note,"pending")==0&&uiRows(test,id,note,"acknowledged")==1,"operator acknowledgment missing");
            click(test,screen,R.id.sync_recovery_load);
            awaitStatus(test,screen,"Review the waiting changes. Changes needing attention will not be sent.");
            require(readText(test,screen,R.id.sync_recovery_details).contains("No unfinished stock changes"),"acknowledged row still waiting");
            main(test,()->require(screen.findViewById(R.id.sync_recovery_send).getVisibility()==android.view.View.GONE,"duplicate send still offered"));
            // A second authenticated device changes stock after the operator's local save.
            final String rejected="Synthetic operator rejected stock change";
            final String reviewedNote="Synthetic checked desktop stock";
            final String closureReason="Synthetic obsolete request";
            loadItem(test,screen,id,"22.00");
            field(test,screen,R.id.sync_adjustment_delta,"-22");
            field(test,screen,R.id.sync_adjustment_reason,rejected);
            click(test,screen,R.id.sync_adjustment_review);
            awaitStatus(test,screen,"Review the stock change before saving.");
            click(test,screen,R.id.sync_adjustment_confirm);
            awaitStatus(test,screen,"Stock change saved on this device — not sent to desktop.");
            require(uiRows(test,id,rejected,"pending")==1,"rejected candidate not staged");
            var competing=SyncSessionExchange.inventory(observer,Instant::now,SyncHttpsTransport::inventory);
            var items=competing.current(Instant.now()).items;
            int itemIndex=-1;
            for(int i=0;i<items.size();i++)if(items.get(i).id.equals(id))itemIndex=i;
            observerStore.enqueueReviewed(observer,competing.review(itemIndex,"-1","Synthetic competing desktop adjustment",Instant.now()),Instant::now);
            require(observerStore.synchronizeReviewed(observer,observerStore.recovery(observer,Instant::now),Instant::now,SyncHttpsTransport::post)==1,"competing change not acknowledged");
            require(quantity(observer,id)==2100,"competing stock change missing");
            click(test,screen,R.id.sync_recovery_load);
            awaitStatus(test,screen,"Review the waiting changes. Changes needing attention will not be sent.");
            click(test,screen,R.id.sync_recovery_send);
            awaitStatus(test,screen,"Desktop response recorded. Review unfinished changes again.");
            require(uiRows(test,id,rejected,"conflict")==1&&quantity(observer,id)==2100,"rejection not retained");
            click(test,screen,R.id.sync_recovery_load);
            awaitStatus(test,screen,"Review the waiting changes. Changes needing attention will not be sent.");
            require(readText(test,screen,R.id.sync_recovery_details).contains("Needs attention — not reviewed"),"conflict not presented");
            main(test,()->require(screen.findViewById(R.id.sync_recovery_send).getVisibility()==android.view.View.GONE,"rejected request can be sent again"));
            click(test,screen,R.id.sync_conflict_record);
            awaitStatus(test,screen,"Enter a review note first.");
            field(test,screen,R.id.sync_conflict_note,reviewedNote);
            click(test,screen,R.id.sync_conflict_record);
            awaitStatus(test,screen,"Review recorded. Reload unfinished changes to review or discard the original request.");
            click(test,screen,R.id.sync_recovery_load);
            awaitStatus(test,screen,"Review the waiting changes. Changes needing attention will not be sent.");
            require(readText(test,screen,R.id.sync_recovery_details).contains(reviewedNote),"review note lost");
            click(test,screen,R.id.sync_conflict_record);
            awaitStatus(test,screen,"Enter a reason for discarding the rejected request.");
            field(test,screen,R.id.sync_conflict_note,closureReason);
            click(test,screen,R.id.sync_conflict_record);
            awaitStatus(test,screen,"Rejected request closed without sending; history retained. Reload desktop inventory before making a new change.");
            try(CatalogStore catalog=new CatalogStore(test.getTargetContext());
                Cursor c=catalog.getReadableDatabase().rawQuery("SELECT o.state,o.hundredths,r.note,c.reason FROM native_sync_outbox o JOIN native_sync_conflict_reviews r ON r.sequence=o.sequence JOIN native_sync_conflict_closures c ON c.sequence=o.sequence WHERE o.item_id=? AND o.note=?",new String[]{id,rejected})){
                require(c.moveToFirst()&&"conflict".equals(c.getString(0))&&c.getLong(1)==-2200&&reviewedNote.equals(c.getString(2))&&closureReason.equals(c.getString(3))&&!c.moveToNext(),"immutable conflict history missing");
            }
            require(quantity(observer,id)==2100,"closure modified desktop");
            click(test,screen,R.id.sync_recovery_load);
            awaitStatus(test,screen,"Review the waiting changes. Changes needing attention will not be sent.");
            require(readText(test,screen,R.id.sync_recovery_details).contains("No unfinished stock changes"),"closed conflict remains waiting");
            // Only a fresh independent inventory read permits a replacement intent.
            loadItem(test,screen,id,"21.00");
            field(test,screen,R.id.sync_adjustment_delta,"1");
            field(test,screen,R.id.sync_adjustment_reason,"Synthetic fresh replacement adjustment");
            click(test,screen,R.id.sync_adjustment_review);
            awaitStatus(test,screen,"Review the stock change before saving.");
            click(test,screen,R.id.sync_adjustment_confirm);
            awaitStatus(test,screen,"Stock change saved on this device — not sent to desktop.");
            click(test,screen,R.id.sync_recovery_load);
            awaitStatus(test,screen,"Review the waiting changes. Changes needing attention will not be sent.");
            click(test,screen,R.id.sync_recovery_send);
            awaitStatus(test,screen,"Desktop response recorded. Review unfinished changes again.");
            require(quantity(observer,id)==2200&&uiRows(test,id,"Synthetic fresh replacement adjustment","acknowledged")==1,"fresh replacement not acknowledged");
            click(test,screen,R.id.sync_customer_load);
            awaitStatus(test,screen,"Desktop customer directory · read only");
            click(test,screen,R.id.sync_cancel);
            awaitStatus(test,screen,"Not connected");
            main(test,()->require(screen.findViewById(R.id.sync_customer_load).getVisibility()==android.view.View.GONE&&screen.findViewById(R.id.sync_customer_details).getVisibility()==android.view.View.GONE&&((android.widget.TextView)screen.findViewById(R.id.sync_customer_details)).length()==0,"disconnected customer directory retained"));
            main(test,()->require(screen.findViewById(R.id.sync_inventory_load).getVisibility()==android.view.View.GONE,"disconnected inventory exposed"));
        }finally{main(test,screen::finish);test.waitForIdleSync();}
    }
    private static void loadItem(android.app.Instrumentation test,android.app.Activity screen,String id,String expected){
        click(test,screen,R.id.sync_inventory_load);
        awaitStatus(test,screen,"Desktop inventory loaded — review a stock change below");
        for(int i=0;i<1000;i++){
            String details=readText(test,screen,R.id.sync_inventory_details);
            if(details.contains("\nID: "+id+"\n")){
                require(details.contains("On hand: "+expected+" sheet"),"fresh desktop stock mismatch");
                return;
            }
            var next=new java.util.concurrent.atomic.AtomicBoolean();
            main(test,()->next.set(screen.findViewById(R.id.sync_inventory_next).isEnabled()));
            if(!next.get())break;
            click(test,screen,R.id.sync_inventory_next);
        }
        throw new AssertionError("fresh fixture not found");
    }
    private static long uiRows(android.app.Instrumentation test,String id,String note,String state){
        try(CatalogStore catalog=new CatalogStore(test.getTargetContext());
            Cursor c=catalog.getReadableDatabase().rawQuery("SELECT count(*) FROM native_sync_outbox WHERE item_id=? AND note=? AND state=?",new String[]{id,note,state})){
            require(c.moveToFirst(),"operator row count unavailable");return c.getLong(0);
        }
    }
    private static void main(android.app.Instrumentation test,Runnable body){
        var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();
        test.runOnMainSync(()->{try{body.run();}catch(Throwable t){failure.set(t);}});
        if(failure.get()!=null)throw new AssertionError("operator widget assertion",failure.get());
    }
    private static void click(android.app.Instrumentation test,android.app.Activity screen,int id){
        main(test,()->{android.view.View v=screen.findViewById(id);require(v!=null&&v.isEnabled()&&v.getVisibility()==android.view.View.VISIBLE&&v.performClick(),"operator action unavailable");});
    }
    private static void field(android.app.Instrumentation test,android.app.Activity screen,int id,String value){
        main(test,()->{android.widget.EditText e=screen.findViewById(id);require(e!=null&&e.isEnabled(),"operator input unavailable");e.setText(value);});
    }
    private static String readText(android.app.Instrumentation test,android.app.Activity screen,int id){
        var value=new java.util.concurrent.atomic.AtomicReference<String>();
        main(test,()->value.set(((android.widget.TextView)screen.findViewById(id)).getText().toString()));
        return value.get();
    }
    private static void awaitStatus(android.app.Instrumentation test,android.app.Activity screen,String expected){
        long deadline=android.os.SystemClock.elapsedRealtime()+15000;
        do{test.waitForIdleSync();if(expected.equals(readText(test,screen,R.id.sync_status)))return;android.os.SystemClock.sleep(50);}
        while(android.os.SystemClock.elapsedRealtime()<deadline);
        throw new AssertionError("operator status not reached: "+expected);
    }

    private static void awaitCustomerBalance(android.app.Instrumentation test,android.app.Activity screen,String expected){
        long deadline=android.os.SystemClock.elapsedRealtime()+15000;
        do{if(readText(test,screen,R.id.sync_customer_balance_details).equals(expected))return;android.os.SystemClock.sleep(50);}
        while(android.os.SystemClock.elapsedRealtime()<deadline);
        throw new AssertionError("desktop customer balance not reached");
    }

    private static void awaitSaleText(android.app.Instrumentation test,android.app.Activity screen,String expected){
        long deadline=android.os.SystemClock.elapsedRealtime()+15000;
        do{if(readText(test,screen,R.id.desktop_sale_summary).contains(expected))return;android.os.SystemClock.sleep(50);}
        while(android.os.SystemClock.elapsedRealtime()<deadline);
        throw new AssertionError("desktop sale did not reach "+expected);
    }

    private static long quantity(SyncOutboxStore.ActiveSession active,String id)throws IOException{
        return SyncSessionExchange.inventory(active,Instant::now,SyncHttpsTransport::inventory).current(Instant.now()).items.stream()
            .filter(i->i.id.equals(id)).findFirst().orElseThrow().onHandHundredths;
    }
    private static void require(boolean value,String label){if(!value)throw new AssertionError(label);}
}
