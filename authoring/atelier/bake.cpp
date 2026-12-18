// CPU reference rasterizer and finite-radius sky occlusion baker for the coast.
#include <cmath>
#include <algorithm>
#include <cstdlib>
#include <vector>
#include <numeric>
using namespace std;
struct V {
    float x,y,z;
    V operator+(V o)const{return {x+o.x,y+o.y,z+o.z};}
    V operator-(V o)const{return {x-o.x,y-o.y,z-o.z};}
    V operator*(float r)const{return {x*r,y*r,z*r};}
    float at(int i)const{return (&x)[i];}
    float dot(V o)const{return x*o.x+y*o.y+z*o.z;}
    V unit()const{return *this*(1/sqrtf(max(1e-16f,dot(*this))));}
    V cross(V o)const{return {y*o.z-z*o.y,z*o.x-x*o.z,x*o.y-y*o.x};}
};
struct F{int a,b,c;};
struct Triangle{
    V p,u,v,c;
    inline float hit(V o,V d,float far)const{
        V h=d.cross(v);float det=u.dot(h);
        if(abs(det)<1.e-10f)return far;
        V s=o-p;float a=s.dot(h)/det;if(a<0||a>1)return far;
        V q=s.cross(u);float b=d.dot(q)/det;if(b<0||a+b>1)return far;
        float t=v.dot(q)/det;
        return (t>.0012f && t<far)? t : far;
    }
};
struct Box {
    V lo{1e9,1e9,1e9},hi{-1e9,-1e9,-1e9};
    int first,last,left=-1,right;
    void point(V p){
        lo={min(lo.x,p.x),min(lo.y,p.y),min(lo.z,p.z)};
        hi={max(hi.x,p.x),max(hi.y,p.y),max(hi.z,p.z)};
    }
    inline bool hit(V o,V inv,float far)const{
        V aa=lo-o, bb=hi-o;
        float a=aa.x*inv.x,b=bb.x*inv.x,c=aa.y*inv.y,d=bb.y*inv.y,e=aa.z*inv.z,f=bb.z*inv.z;
        float u=max(max(min(a,b),min(c,d)),max(0.f,min(e,f)));
        float v=min(min(max(a,b),max(c,d)),min(far,max(e,f)));
        return u<=v;
    }
};
struct Tree {
    vector<Triangle> ts;
    vector<Box> nodes;
    int split(int f,int l){
        int now=nodes.size();nodes.emplace_back();
        Box x;x.first=f;x.last=l;Box center;
        for(int i=f;i<l;i++){
            auto & t=ts[i];x.point(t.p);x.point(t.p+t.u);x.point(t.p+t.v);center.point(t.c);
        }
        if(l-f>6){
            V len=center.hi-center.lo;
            int axis=len.x>len.y?0:1;if(len.z>len.at(axis))axis=2;
            int m=(l+f)>>1;
            nth_element(ts.begin()+f,ts.begin()+m,ts.begin()+l,[=](const Triangle&a,const Triangle&b){return a.c.at(axis)<b.c.at(axis);});
            x.left=split(f,m);x.right=split(m,l);
        }
        nodes[now]=x;return now;
    }
    float shot(V o,V d,float far)const{
        int stack[50];int n=1;stack[0]=0;V inv{1/(d.x+1e-17f),1/(d.y+1e-17f),1/(d.z+1e-17f)};
        while(n){
            const Box &x=nodes[stack[--n]];
            if(!x.hit(o,inv,far))continue;
            if(x.left<0){
                for(int i=x.first;i!=x.last;i++)far=ts[i].hit(o,d,far);
            } else {stack[n++]=x.left; stack[n++]=x.right;}
        }
        return far;
    }
};
extern "C" __declspec(dllexport) void bake(int n,int m,V *ps,V*ns,F*fac,V*dst,int samples){
    Tree tree;
    for(int i=0;i<m;i++){
        auto f=fac[i];auto p=ps[f.a];auto q=ps[f.b];auto r=ps[f.c];
        tree.ts.push_back({p,q-p,r-p,(p+q+r)*(1.f/3)});
    }
    tree.split(0,m);
    V sun=V{-.39f,.79f,-1.f}.unit();
    #pragma omp parallel for schedule(dynamic,128) num_threads(8)
    for(int i=0;i<n;i++){
        auto v=ns[i];auto a=ps[i]+v*.0035f;
        auto u=v.cross(abs(v.x)<.84f ? V{1,0,0}:V{0,0,1}).unit(),w=v.cross(u);
        float ao=0,s=0,sky=0;
        for(int k=0;k<samples;k++){
            float t=(k+.5f)/samples,y=sqrtf(1.f-t),radius=sqrtf(t);
            float angle=k*2.39996323f;
            float x=cosf(angle)*radius,z=sinf(angle)*radius;
            auto d=u*x+v*y+w*z;
            float dist=tree.shot(a,d,9.f);
            ao+=expf(-dist*5.5f);
            sky+=dist>8.95f ? .64f+.36f*d.y : .24f*(1-expf(-dist*.57f));
            if(v.dot(sun)>-.04f){
                V dir=sun+V{x*.031f,z*.03f+x*.009f,0};
                if(tree.shot(a,dir,22.f)>21.f)s+=1;
            }
        }
        dst[i]=V{ao,s,sky}*(1.f/samples);
    }
}

inline V mix(V a,V b,float t){return a+(b-a)*t;}
extern "C" __declspec(dllexport) void render(int w,int h,float fl,int count,F* fs,V* p,V* c,float* depth,V* image){
    const float near=.047f;
    for(int t=0;t<count;t++){
        int f[]={fs[t].a,fs[t].b,fs[t].c};
        V vs[5],cs[5];int ct=0;
        for(int i=0,j=2;i<3;j=i++){
            V a=p[f[j]],b=p[f[i]];
            if((a.z<near)!=(b.z<near)){
                float q=(near-a.z)/(b.z-a.z);
                vs[ct]=mix(a,b,q);cs[ct++]=mix(c[f[j]],c[f[i]],q);
            }
            if(b.z>=near){vs[ct]=b;cs[ct++]=c[f[i]];}
        }
        for(int j=0;j<ct;j++){
            float iz=1.f/vs[j].z;vs[j]={w*.5f+fl*vs[j].x*iz,h*.5f-fl*vs[j].y*iz,iz};cs[j]=cs[j]*iz;
        }
        for(int i=1;i<ct-1;i++){
            V a=vs[0],b=vs[i],d=vs[i+1];auto ab=b-a,ad=d-a;
            float det=ab.x*ad.y-ab.y*ad.x;if(abs(det)<1.e-9f)continue;
            int u0=max(0,(int)floorf(min(min(a.x,b.x),d.x))),u1=min(w-1,(int)ceilf(max(max(a.x,b.x),d.x)));
            int v0=max(0,(int)floorf(min(min(a.y,b.y),d.y))),v1=min(h-1,(int)ceilf(max(max(a.y,b.y),d.y)));
            for(int y=v0;y<=v1;y++)for(int x=u0;x<=u1;x++){
                float dx=x+.5f-a.x,dy=y+.5f-a.y;float m=(dx*ad.y-dy*ad.x)/det,n=(dy*ab.x-dx*ab.y)/det;
                if(m<-.000001f||n<-.000001f||m+n>1.000001f)continue;
                float r=1-m-n;int j=y*w+x;
                float z=r*a.z+m*b.z+n*d.z;
                if(z>depth[j]){depth[j]=z;image[j]=(cs[0]*r+cs[i]*m+cs[i+1]*n)*(1.f/z);}
            }
        }
    }
}

