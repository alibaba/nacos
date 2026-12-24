/*
 * Copyright 1999-2018 Alibaba Group Holding Ltd.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.alibaba.nacos.plugin.auth.impl.users;

/**
 * Nacos User.
 *
 * @author nkorange
 * @since 1.2.0
 */
public class NacosUser extends User {
    
    private String token;
    
    private boolean globalAdmin = false;
    
    private transient String passwordFingerprint;
    
    public NacosUser() {
    }
    
    public NacosUser(String userName) {
        setUserName(userName);
    }
    
    public NacosUser(String userName, String token) {
        setUserName(userName);
        this.token = token;
    }
    
    public String getToken() {
        return token;
    }
    
    public void setToken(String token) {
        this.token = token;
    }
    
    public boolean isGlobalAdmin() {
        return globalAdmin;
    }
    
    public void setGlobalAdmin(boolean globalAdmin) {
        this.globalAdmin = globalAdmin;
    }
    
    public String getPasswordFingerprint() {
        return passwordFingerprint;
    }
    
    public void setPasswordFingerprint(String passwordFingerprint) {
        this.passwordFingerprint = passwordFingerprint;
    }
    
    @Override
    public String toString() {
        return "NacosUser{" + "token='" + token + '\'' + ", globalAdmin=" + globalAdmin + '}';
    }
}
