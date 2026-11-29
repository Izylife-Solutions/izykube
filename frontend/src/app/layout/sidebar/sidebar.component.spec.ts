/*
 * IzyKube
 * Copyright (c) 2026-present Izylife Solutions s.r.l.
 * Author: Giuseppe Cassata
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as published
 * by the Free Software Foundation, either version 3 of the License,
 * or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { SidebarComponent } from './sidebar.component';

describe('SidebarComponent', () => {
  beforeEach(() => {
    localStorage.removeItem('izykube.sidebar.collapsed');
    TestBed.configureTestingModule({ declarations: [SidebarComponent] });
  });

  it('emits the page clicked and marks the current one', () => {
    const fixture = TestBed.createComponent(SidebarComponent);
    fixture.componentInstance.view = 'namespaces';
    fixture.detectChanges();
    const items = fixture.debugElement.queryAll(By.css('button.sidebar__item'));
    expect(items.map(i => i.nativeElement.textContent)).toEqual([
      jasmine.stringContaining('Dashboard'),
      jasmine.stringContaining('Namespaces'),
      jasmine.stringContaining('Help'),
    ]);
    expect(items[1].nativeElement.getAttribute('aria-current')).toBe('page');

    const emitted: string[] = [];
    fixture.componentInstance.navigate.subscribe(v => emitted.push(v));
    items[0].nativeElement.click();
    expect(emitted).toEqual(['dashboard']);
  });

  it('shows the diagram namespace while a diagram is open', () => {
    const fixture = TestBed.createComponent(SidebarComponent);
    fixture.componentInstance.view = 'diagram';
    fixture.componentInstance.namespace = 'demo';
    fixture.detectChanges();
    const current = fixture.debugElement.query(By.css('.sidebar__item--static'));
    expect(current.nativeElement.textContent).toContain('demo');
  });

  it('remembers the collapsed state', () => {
    const fixture = TestBed.createComponent(SidebarComponent);
    fixture.componentInstance.toggle();
    expect(localStorage.getItem('izykube.sidebar.collapsed')).toBe('true');
    expect(TestBed.createComponent(SidebarComponent).componentInstance.collapsed).toBeTrue();
  });
});
