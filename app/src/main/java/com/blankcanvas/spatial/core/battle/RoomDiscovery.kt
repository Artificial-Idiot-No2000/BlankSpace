package com.blankcanvas.spatial.core.battle

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.Closeable
import java.util.ArrayDeque

/** DNS-SD is scoped to the open lobby. Publish a generic service with no PIN or player data. */
@Suppress("DEPRECATION")
internal class RoomDiscovery(context:Context):Closeable {
    private val nsd=context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val type="_blankcanvas._tcp."
    val nearby=MutableStateFlow<List<String>>(emptyList())
    private val names=mutableSetOf<String>()
    private val pending=ArrayDeque<NsdServiceInfo>()
    private val found=mutableMapOf<String,String>()
    private var active=false
    private var looking=false
    private var registering=false
    private var resolving=false
    private var expectedPort=0

    private val publication=object:NsdManager.RegistrationListener {
        override fun onServiceRegistered(info:NsdServiceInfo)=registered()
        override fun onRegistrationFailed(info:NsdServiceInfo,code:Int)=Unit
        override fun onServiceUnregistered(info:NsdServiceInfo)=Unit
        override fun onUnregistrationFailed(info:NsdServiceInfo,code:Int)=Unit
    }
    @Synchronized private fun registered() {
        if(!active) runCatching { nsd?.unregisterService(publication) }
    }
    private val browser=object:NsdManager.DiscoveryListener {
        override fun onServiceFound(info:NsdServiceInfo)=queue(info)
        override fun onServiceLost(info:NsdServiceInfo)=remove(info.serviceName)
        override fun onDiscoveryStarted(serviceType:String)=Unit
        override fun onDiscoveryStopped(serviceType:String)=Unit
        override fun onStartDiscoveryFailed(serviceType:String,code:Int)=Unit
        override fun onStopDiscoveryFailed(serviceType:String,code:Int)=Unit
    }
    @Synchronized fun start(publish:Boolean,port:Int) {
        if(active) return
        val manager=nsd ?: return
        active=true
        expectedPort=port
        runCatching {
            if(publish) {
                val info=NsdServiceInfo().apply {
                    serviceType=type
                    serviceName="BlankCanvas 2"
                    setPort(port)
                }
                registering=true
                manager.registerService(info,NsdManager.PROTOCOL_DNS_SD,publication)
            } else {
                looking=true
                manager.discoverServices(type,NsdManager.PROTOCOL_DNS_SD,browser)
            }
        }
    }
    @Synchronized private fun queue(info:NsdServiceInfo) {
        if(!active || names.size>=12 || !info.serviceName.startsWith("BlankCanvas 2") || !names.add(info.serviceName)) return
        pending.add(info)
        resolveNext()
    }
    @Synchronized private fun remove(name:String) {
        names.remove(name)
        found.remove(name)
        nearby.value=found.values.distinct()
    }

    // Older Android runtimes can resolve one service at a time.
    @Synchronized private fun resolveNext() {
        if(!active || resolving || nsd==null) return
        val info=pending.pollFirst() ?: return
        resolving=true
        try {
            nsd.resolveService(info,object:NsdManager.ResolveListener {
                override fun onServiceResolved(service:NsdServiceInfo) {
                    val address=service.host?.hostAddress
                    resolved(info.serviceName,if(service.port==expectedPort) address else null)
                }
                override fun onResolveFailed(service:NsdServiceInfo,code:Int)=resolved(info.serviceName,null)
            })
        } catch(_:Exception) { resolved(info.serviceName,null) }
    }

    @Synchronized private fun resolved(name:String,address:String?) {
        resolving=false
        if(!active) return
        if(name in names && address!=null && RoomWire.privateAddress(address)!=null) {
            found[name]=address
            nearby.value=found.values.distinct()
        }
        resolveNext()
    }

    @Synchronized override fun close() {
        active=false
        if(looking) runCatching { nsd?.stopServiceDiscovery(browser) }
        if(registering) runCatching { nsd?.unregisterService(publication) }
        looking=false
        registering=false
        found.clear()
        names.clear()
        pending.clear()
        nearby.value=emptyList()
    }
}
