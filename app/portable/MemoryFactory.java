// SPDX-License-Identifier: GPL-3.0-or-later
import java.util.Map; import java.util.HashMap;
public final class MemoryFactory implements java.util.prefs.PreferencesFactory {
        private final java.util.prefs.Preferences root=new MemoryPreferences(null,"");
        public java.util.prefs.Preferences userRoot(){return root;}
        public java.util.prefs.Preferences systemRoot(){return root;}
    public static final class MemoryPreferences extends java.util.prefs.AbstractPreferences {
        private final Map<String,String> values=new HashMap<>();
        private final Map<String,MemoryPreferences> children=new HashMap<>();
        MemoryPreferences(java.util.prefs.AbstractPreferences parent,String name){super(parent,name);}
        protected void putSpi(String key,String value){values.put(key,value);}
        protected String getSpi(String key){return values.get(key);}
        protected void removeSpi(String key){values.remove(key);}
        protected void removeNodeSpi(){values.clear();children.clear();}
        protected String[] keysSpi(){return values.keySet().toArray(new String[0]);}
        protected String[] childrenNamesSpi(){return children.keySet().toArray(new String[0]);}
        protected java.util.prefs.AbstractPreferences childSpi(String name){return children.computeIfAbsent(name,n->new MemoryPreferences(this,n));}
        protected void syncSpi(){}
        protected void flushSpi(){}
    }}
